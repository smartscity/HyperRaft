package io.hyperraft.server;

import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.runtime.replica.ReplicaDispatcher;
import io.hyperraft.runtime.replica.ReplicaRuntime;
import io.hyperraft.runtime.replica.ReplicaView;
import io.hyperraft.server.config.ServerConfig;
import io.hyperraft.server.config.ServerResources;
import io.hyperraft.storage.election.FileElectionMetadataStorage;
import io.hyperraft.storage.log.FileLogStorage;
import io.hyperraft.transport.peer.PeerTransport;
import io.hyperraft.transport.peer.PeerTransportProvider;
import io.hyperraft.transport.peer.TransportConfig;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.ServiceLoader;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicLong;

public final class HyperRaftServer implements AutoCloseable {
    private final ServerConfig config;
    private final PeerTransport transport;
    private final Map<GroupId, ReplicaRuntime> replicas;
    private final ReplicaDispatcher dispatcher;
    private final AtomicLong unknownGroupMessages = new AtomicLong();
    private ServerResources resources;
    private boolean closed;

    private HyperRaftServer(ServerConfig config) {
        this.config = Objects.requireNonNull(config, "config");
        this.transport = createTransport(config.node().endpoint(), config.transport());
        Map<GroupId, ReplicaRuntime> assembled = new LinkedHashMap<>();
        for (var group : config.groups().entrySet()) {
            Map<NodeId, Endpoint> peers = new LinkedHashMap<>();
            for (var member : group.getValue().currentMembers()) {
                NodeId id = member.nodeId();
                peers.put(id, config.discovery().registry().nodes().get(id).endpoint());
            }
            GroupId groupId = group.getKey();
            assembled.put(groupId, new ReplicaRuntime(config.clusterId(), groupId,
                    config.node().nodeId(), group.getValue(), peers, config.election(),
                    new FileElectionMetadataStorage(config.storage().directory(),
                            config.node().nodeId(), groupId),
                    new FileLogStorage(config.storage().directory(),
                            config.node().nodeId(), groupId), transport));
        }
        replicas = Collections.unmodifiableMap(assembled);
        dispatcher = new ReplicaDispatcher(assembled.values().stream().toList());
    }

    public static HyperRaftServer create(ServerConfig config) {
        return new HyperRaftServer(config);
    }

    private static PeerTransport createTransport(Endpoint endpoint, TransportConfig config) {
        PeerTransportProvider<?> match = null;
        for (PeerTransportProvider<?> provider : ServiceLoader.load(PeerTransportProvider.class)) {
            if (provider.name().equals(config.provider())) {
                if (match != null) {
                    throw new IllegalStateException("duplicate transport provider: "
                            + config.provider());
                }
                match = provider;
            }
        }
        if (match == null) {
            throw new IllegalStateException("transport provider unavailable: "
                    + config.provider());
        }
        return createTypedTransport(match, endpoint, config);
    }

    private static <C extends TransportConfig> PeerTransport createTypedTransport(
            PeerTransportProvider<C> provider, Endpoint endpoint, TransportConfig config) {
        C typed = provider.configType().cast(config);
        return provider.create(endpoint, typed);
    }

    public synchronized void start() {
        if (closed || resources != null) {
            throw new IllegalStateException("server closed or already started");
        }
        resources = new ServerResources(config.node().nodeId());
        try {
            for (ReplicaRuntime replica : replicas.values()) {
                replica.start(resources.executor());
            }
            transport.start(this::routePeerMessage, resources.executor());
            dispatcher.start(resources.executor());
        } catch (RuntimeException exception) {
            dispatcher.close();
            transport.close();
            resources.close();
            replicas.values().forEach(ReplicaRuntime::stop);
            resources = null;
            closed = true;
            throw exception;
        }
    }

    public synchronized void stop() {
        if (resources != null) {
            dispatcher.close();
            transport.close();
            resources.close();
            replicas.values().forEach(ReplicaRuntime::stop);
            resources = null;
        }
        closed = true;
    }

    public boolean running() {
        return !closed && replicas.values().stream().allMatch(ReplicaRuntime::running);
    }

    public ServerConfig config() {
        return config;
    }

    public ReplicaRuntime replica() {
        return replica(config.groupId());
    }

    public ReplicaView view() {
        return replica().view();
    }

    public Map<GroupId, ReplicaRuntime> replicas() {
        return replicas;
    }

    public ReplicaRuntime replica(GroupId groupId) {
        ReplicaRuntime replica = replicas.get(groupId);
        if (replica == null) {
            throw new IllegalArgumentException("UNKNOWN_GROUP: " + groupId);
        }
        return replica;
    }

    public ReplicaView view(GroupId groupId) {
        return replica(groupId).view();
    }

    /** Local durable append; the returned entry is not a quorum commit receipt. */
    public CompletableFuture<LogEntry> append(GroupId groupId, byte[] payload) {
        return replica(groupId).append(payload);
    }

    public long unknownGroupMessages() {
        return unknownGroupMessages.get();
    }

    private void routePeerMessage(io.hyperraft.transport.peer.PeerMessage message) {
        if (!config.clusterId().equals(message.clusterId())) {
            return;
        }
        ReplicaRuntime replica = replicas.get(message.groupId());
        if (replica == null) {
            unknownGroupMessages.incrementAndGet();
            return;
        }
        replica.onPeerMessage(message);
    }

    @Override
    public synchronized void close() {
        stop();
    }
}

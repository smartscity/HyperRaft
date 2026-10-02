package io.hyperraft.server;

import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.runtime.replica.ReplicaRuntime;
import io.hyperraft.runtime.replica.ReplicaView;
import io.hyperraft.server.config.ServerConfig;
import io.hyperraft.server.config.ServerResources;
import io.hyperraft.storage.election.FileElectionMetadataStorage;
import io.hyperraft.transport.peer.PeerTransport;
import io.hyperraft.transport.peer.PeerTransportProvider;
import io.hyperraft.transport.peer.TransportConfig;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.ServiceLoader;

public final class HyperRaftServer implements AutoCloseable {
    private final ServerConfig config;
    private final PeerTransport transport;
    private final ReplicaRuntime replica;
    private ServerResources resources;
    private boolean closed;

    private HyperRaftServer(ServerConfig config) {
        this.config = Objects.requireNonNull(config, "config");
        this.transport = createTransport(config.node().endpoint(), config.transport());
        Map<NodeId, Endpoint> peers = new HashMap<>();
        for (var member : config.membership().currentMembers()) {
            NodeId id = member.nodeId();
            peers.put(id, config.discovery().registry().nodes().get(id).endpoint());
        }
        this.replica = new ReplicaRuntime(config.clusterId(), config.groupId(),
                config.node().nodeId(), config.membership(), peers, config.election(),
                new FileElectionMetadataStorage(config.storage().directory(),
                        config.node().nodeId(), config.groupId()), transport);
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
            replica.start(resources.executor());
            transport.start(replica::onPeerMessage, resources.executor());
        } catch (RuntimeException exception) {
            replica.stop();
            transport.close();
            resources.close();
            resources = null;
            closed = true;
            throw exception;
        }
    }

    public synchronized void stop() {
        if (resources != null) {
            replica.stop();
            transport.close();
            resources.close();
            resources = null;
        }
        closed = true;
    }

    public boolean running() {
        return replica.running();
    }

    public ServerConfig config() {
        return config;
    }

    public ReplicaRuntime replica() {
        return replica;
    }

    public ReplicaView view() {
        return replica.view();
    }

    @Override
    public synchronized void close() {
        stop();
    }
}

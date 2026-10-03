package io.hyperraft.server;

import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.core.state.StateMachine;
import io.hyperraft.runtime.replica.ReplicaDispatcher;
import io.hyperraft.runtime.replica.ReplicaRuntime;
import io.hyperraft.runtime.replica.ReplicaView;
import io.hyperraft.runtime.config.ReadSettings;
import io.hyperraft.runtime.state.ApplyCoordinator;
import io.hyperraft.runtime.state.ApplyView;
import io.hyperraft.runtime.state.CommittedEntryApplier;
import io.hyperraft.runtime.state.TypedStateMachineApplier;
import io.hyperraft.server.config.ServerConfig;
import io.hyperraft.server.config.ServerResources;
import io.hyperraft.server.config.TypedWriteSettings;
import io.hyperraft.server.write.WriteCompletionTracker;
import io.hyperraft.server.query.QueryCompletionTracker;
import io.hyperraft.server.query.QueryProcessView;
import io.hyperraft.storage.election.FileElectionMetadataStorage;
import io.hyperraft.storage.log.FileLogStorage;
import io.hyperraft.storage.log.LogStorage;
import io.hyperraft.transport.peer.PeerTransport;
import io.hyperraft.transport.peer.PeerTransportProvider;
import io.hyperraft.transport.peer.TransportConfig;
import io.hyperraft.transport.aeron.config.AeronTransportConfig;
import io.hyperraft.transport.aeron.peer.AeronPeerTransport;
import io.hyperraft.transport.aeron.rpc.AeronWriteServer;
import io.hyperraft.transport.codec.CommandCodec;
import io.hyperraft.transport.codec.DefaultCommandCodec;
import io.hyperraft.transport.codec.DefaultQueryCodec;
import io.hyperraft.transport.codec.QueryCodec;
import io.hyperraft.transport.rpc.QueryRequest;
import io.hyperraft.transport.rpc.QueryResponse;
import io.hyperraft.transport.rpc.QueryStatus;
import io.hyperraft.transport.rpc.WriteRequest;
import io.hyperraft.transport.rpc.WriteResponse;
import io.hyperraft.transport.rpc.WriteStatus;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.List;
import java.util.Objects;
import java.util.ServiceLoader;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicLong;

public final class HyperRaftServer implements AutoCloseable {
    private final ServerConfig config;
    private final PeerTransport transport;
    private final Map<GroupId, ReplicaRuntime> replicas;
    private final ReplicaDispatcher dispatcher;
    private final ApplyCoordinator applyCoordinator;
    private final int stateStripes;
    private final Set<GroupId> typedGroups;
    private final AeronWriteServer writeServer;
    private final WriteCompletionTracker writeTracker;
    private final QueryCompletionTracker queryTracker;
    private final AtomicLong unknownGroupMessages = new AtomicLong();
    private final AtomicLong failedWriteResponses = new AtomicLong();
    private final AtomicLong failedQueryResponses = new AtomicLong();
    private ServerResources resources;
    private boolean closed;

    private HyperRaftServer(ServerConfig config,
                            Map<GroupId, CommittedEntryApplier> appliers,
                            TypedWriteSettings settings,
                            Set<GroupId> typedGroups,
                            Map<GroupId, StateMachine> stateMachines,
                            QueryCodec queryCodec,
                            ReadSettings readSettings) {
        this.config = Objects.requireNonNull(config, "config");
        this.stateStripes = settings.stateStripes();
        this.typedGroups = Set.copyOf(typedGroups);
        this.transport = createTransport(config.node().endpoint(), config.transport());
        Map<GroupId, LogStorage> logs = new LinkedHashMap<>();
        for (GroupId groupId : config.groups().keySet()) {
            logs.put(groupId, new FileLogStorage(config.storage().directory(),
                    config.node().nodeId(), groupId));
        }
        for (GroupId groupId : typedGroups) {
            if (logs.get(groupId).commitIndex() > 0) {
                throw new IllegalStateException("RECOVERY_REQUIRED: " + groupId.value());
            }
        }
        applyCoordinator = new ApplyCoordinator(logs, appliers, stateStripes,
                settings.maxEntriesPerDrain(), settings.slowApplyThreshold(),
                readSettings.maxPendingReadsPerGroup());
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
                    logs.get(groupId), transport, applyCoordinator, readSettings));
        }
        replicas = Collections.unmodifiableMap(assembled);
        dispatcher = new ReplicaDispatcher(assembled.values().stream().toList());
        if (typedGroups.isEmpty()) {
            writeServer = null;
            writeTracker = null;
            queryTracker = null;
        } else {
            if (!(config.transport() instanceof AeronTransportConfig aeronConfig)) {
                throw new IllegalArgumentException("Typed Write MVP requires Aeron transport");
            }
            writeServer = new AeronWriteServer(config.node().endpoint(), aeronConfig);
            writeTracker = new WriteCompletionTracker(replicas, applyCoordinator,
                    settings.maxPendingWrites(), settings.pendingTimeout(),
                    this::sendWriteResponse);
            queryTracker = new QueryCompletionTracker(replicas, stateMachines,
                    applyCoordinator, queryCodec, readSettings, this::sendQueryResponse);
        }
    }

    public static HyperRaftServer create(ServerConfig config) {
        Map<GroupId, CommittedEntryApplier> noOp = new LinkedHashMap<>();
        for (GroupId groupId : config.groups().keySet()) {
            noOp.put(groupId, entry -> { });
        }
        return new HyperRaftServer(config, noOp, TypedWriteSettings.defaults(),
                Set.of(), Map.of(), new DefaultQueryCodec(), ReadSettings.defaults());
    }

    /** MVP-only internal Apply SPI; this does not define the business StateMachine API. */
    public static HyperRaftServer create(ServerConfig config,
                                         Map<GroupId, CommittedEntryApplier> appliers,
                                         int stateStripes) {
        TypedWriteSettings defaults = TypedWriteSettings.defaults();
        return new HyperRaftServer(config, appliers,
                new TypedWriteSettings(stateStripes, defaults.maxEntriesPerDrain(),
                        defaults.slowApplyThreshold(), defaults.maxPendingWrites(),
                        defaults.pendingTimeout()), Set.of(), Map.of(),
                new DefaultQueryCodec(), ReadSettings.defaults());
    }

    public static HyperRaftServer createTyped(ServerConfig config,
                                              Map<GroupId, StateMachine> stateMachines) {
        return createTyped(config, stateMachines, new DefaultCommandCodec(),
                TypedWriteSettings.defaults());
    }

    public static HyperRaftServer createTyped(ServerConfig config,
                                              Map<GroupId, StateMachine> stateMachines,
                                              CommandCodec codec,
                                              TypedWriteSettings settings) {
        return createTyped(config, stateMachines, codec, new DefaultQueryCodec(),
                settings, ReadSettings.defaults());
    }

    public static HyperRaftServer createTyped(ServerConfig config,
                                              Map<GroupId, StateMachine> stateMachines,
                                              CommandCodec codec, QueryCodec queryCodec,
                                              TypedWriteSettings settings,
                                              ReadSettings readSettings) {
        Objects.requireNonNull(config, "config");
        Objects.requireNonNull(stateMachines, "stateMachines");
        Objects.requireNonNull(codec, "codec");
        Objects.requireNonNull(settings, "settings");
        Objects.requireNonNull(queryCodec, "queryCodec");
        Objects.requireNonNull(readSettings, "readSettings");
        if (stateMachines.isEmpty() || !config.groups().keySet()
                .containsAll(stateMachines.keySet())) {
            throw new IllegalArgumentException("typed Group configuration mismatch");
        }
        IdentityHashMap<StateMachine, Boolean> identities = new IdentityHashMap<>();
        for (StateMachine machine : stateMachines.values()) {
            if (identities.put(Objects.requireNonNull(machine, "StateMachine"), true) != null) {
                throw new IllegalArgumentException("StateMachine instance shared by Groups");
            }
        }
        Map<GroupId, CommittedEntryApplier> appliers = new LinkedHashMap<>();
        for (GroupId groupId : config.groups().keySet()) {
            StateMachine machine = stateMachines.get(groupId);
            appliers.put(groupId, machine == null ? entry -> { }
                    : new TypedStateMachineApplier(machine, codec));
        }
        return new HyperRaftServer(config, appliers, settings,
                stateMachines.keySet(), stateMachines, queryCodec, readSettings);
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
        resources = new ServerResources(config.node().nodeId(), stateStripes);
        try {
            applyCoordinator.start(resources.stateExecutor());
            for (ReplicaRuntime replica : replicas.values()) {
                replica.start(resources.executor());
            }
            transport.start(this::routePeerMessage, resources.executor());
            dispatcher.start(resources.executor());
            if (writeServer != null) {
                writeServer.start(this::acceptWriteRequest, this::acceptQueryRequest,
                        () -> { writeTracker.tick(); queryTracker.tick(); },
                        resources.executor());
            }
        } catch (RuntimeException exception) {
            if (writeTracker != null) writeTracker.stop();
            if (queryTracker != null) queryTracker.stop();
            if (writeServer != null) writeServer.close();
            dispatcher.close();
            transport.close();
            applyCoordinator.close();
            resources.close();
            replicas.values().forEach(ReplicaRuntime::stop);
            resources = null;
            closed = true;
            throw exception;
        }
    }

    public synchronized void stop() {
        if (resources != null) {
            closed = true;
            if (writeTracker != null) writeTracker.stop();
            if (queryTracker != null) queryTracker.stop();
            if (writeServer != null) writeServer.close();
            applyCoordinator.close();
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

    public ApplyView applyView(GroupId groupId) {
        return applyCoordinator.view(groupId);
    }

    public int maxPendingApplyGroups() {
        return applyCoordinator.maxPendingGroups();
    }

    public int pendingApplyGroups() {
        return applyCoordinator.pendingGroups();
    }

    public long enqueuedApplyGroups() {
        return applyCoordinator.enqueuedGroups();
    }

    public int pendingWrites(GroupId groupId) {
        return writeTracker == null ? 0 : writeTracker.pending(groupId);
    }

    public long acceptedWriteRequests(GroupId groupId) {
        return writeTracker == null ? 0 : writeTracker.accepted(groupId);
    }

    public long failedWriteResponses() {
        return failedWriteResponses.get();
    }

    public int pendingReads(GroupId groupId) {
        return queryTracker == null ? 0 : queryTracker.pending(groupId);
    }

    public List<QueryProcessView> queryProcesses(GroupId groupId) {
        return queryTracker == null ? List.of() : queryTracker.processList(groupId);
    }

    public long slowQueryCount(GroupId groupId) {
        return queryTracker == null ? 0 : queryTracker.slowQueries(groupId);
    }

    public long querySuccessCount(GroupId groupId) {
        return queryTracker == null ? 0 : queryTracker.successes(groupId);
    }

    public long queryFailureCount(GroupId groupId) {
        return queryTracker == null ? 0 : queryTracker.failures(groupId);
    }

    public long localReadCount(GroupId groupId) {
        return queryTracker == null ? 0 : queryTracker.localReads(groupId);
    }

    public long linearizableReadCount(GroupId groupId) {
        return queryTracker == null ? 0 : queryTracker.linearizableReads(groupId);
    }

    public long readTimeoutCount(GroupId groupId) {
        return queryTracker == null ? 0 : queryTracker.timeouts(groupId);
    }

    public long readBackpressureCount(GroupId groupId) {
        return queryTracker == null ? 0 : queryTracker.backpressured(groupId);
    }

    public long readLeadershipInvalidationCount(GroupId groupId) {
        return queryTracker == null ? 0 : queryTracker.leadershipInvalidations(groupId);
    }

    public long readBarrierWaitCount(GroupId groupId) {
        return queryTracker == null ? 0 : queryTracker.barrierWaits(groupId);
    }

    public long failedQueryResponses() { return failedQueryResponses.get(); }

    public long peerTransportBackpressuredOffers() {
        return transport instanceof AeronPeerTransport aeron
                ? aeron.backpressuredOffers() : 0;
    }

    public long peerTransportOutboundRejections() {
        return transport instanceof AeronPeerTransport aeron
                ? aeron.outboundRejections() : 0;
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

    private void acceptWriteRequest(WriteRequest request) {
        if (!config.clusterId().equals(request.clusterId())) {
            sendWriteResponse(request.replyEndpoint(), WriteResponse.failure(
                    request.requestId(), WriteStatus.INVALID_REQUEST, null));
        } else if (!typedGroups.contains(request.groupId())) {
            sendWriteResponse(request.replyEndpoint(), WriteResponse.failure(
                    request.requestId(), replicas.containsKey(request.groupId())
                            ? WriteStatus.INVALID_REQUEST : WriteStatus.NOT_LEADER, null));
        } else {
            writeTracker.accept(request);
        }
    }

    private void acceptQueryRequest(QueryRequest request) {
        if (!config.clusterId().equals(request.clusterId())) {
            sendQueryResponse(request.replyEndpoint(), QueryResponse.failure(
                    request.requestId(), QueryStatus.INVALID_REQUEST, null));
        } else if (queryTracker == null) {
            sendQueryResponse(request.replyEndpoint(), QueryResponse.failure(
                    request.requestId(), QueryStatus.UNKNOWN_GROUP, null));
        } else {
            queryTracker.accept(request);
        }
    }

    private void sendWriteResponse(Endpoint endpoint, WriteResponse response) {
        writeServer.send(endpoint, response).whenComplete((ignored, failure) -> {
            if (failure != null) failedWriteResponses.incrementAndGet();
        });
    }

    private void sendQueryResponse(Endpoint endpoint, QueryResponse response) {
        writeServer.send(endpoint, response).whenComplete((ignored, failure) -> {
            if (failure != null) failedQueryResponses.incrementAndGet();
        });
    }

    @Override
    public synchronized void close() {
        stop();
    }
}

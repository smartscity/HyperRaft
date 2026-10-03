package io.hyperraft.server;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.core.state.StateMachine;
import io.hyperraft.core.state.StateMachineFactory;
import io.hyperraft.runtime.config.ReadSettings;
import io.hyperraft.runtime.snapshot.SnapshotService;
import io.hyperraft.runtime.replica.ReplicaRuntime;
import io.hyperraft.runtime.replica.ReplicaView;
import io.hyperraft.runtime.state.ApplyCoordinator;
import io.hyperraft.runtime.state.ApplyView;
import io.hyperraft.runtime.state.CommittedEntryApplier;
import io.hyperraft.server.config.ServerConfig;
import io.hyperraft.server.config.TypedWriteSettings;
import io.hyperraft.server.query.QueryProcessView;
import io.hyperraft.server.rpc.ClientService;
import io.hyperraft.transport.codec.CommandCodec;
import io.hyperraft.transport.codec.QueryCodec;
import io.hyperraft.storage.snapshot.SnapshotDescriptor;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/**
 * Public facade over the independently assembled Server subsystems.
 */
public final class HyperRaftServer implements AutoCloseable {
    private final ServerConfig config;
    private final HostedReplicas replicas;
    private final ApplyCoordinator applyCoordinator;
    private final SnapshotService snapshots;
    private final ClientService clients;
    private final PeerService peers;
    private final ServerLifecycle lifecycle;

    HyperRaftServer(
            ServerConfig config,
            HostedReplicas replicas,
            ApplyCoordinator apply,
            SnapshotService snapshots,
            ClientService clients,
            PeerService peers,
            ServerLifecycle lifecycle) {
        this.config = config;
        this.replicas = replicas;
        this.applyCoordinator = apply;
        this.snapshots = snapshots;
        this.clients = clients;
        this.peers = peers;
        this.lifecycle = lifecycle;
    }

    public static HyperRaftServer create(ServerConfig config) {
        return ServerAssembler.create(config);
    }

    public static HyperRaftServer create(
            ServerConfig config, Map<GroupId, CommittedEntryApplier> appliers, int stateStripes) {
        return ServerAssembler.create(config, appliers, stateStripes);
    }

    public static HyperRaftServer createTyped(
            ServerConfig config, Map<GroupId, StateMachine> stateMachines) {
        return ServerAssembler.createTyped(config, stateMachines);
    }

    public static HyperRaftServer createTyped(
            ServerConfig config,
            Map<GroupId, StateMachine> stateMachines,
            CommandCodec codec,
            TypedWriteSettings settings) {
        return ServerAssembler.createTyped(config, stateMachines, codec, settings);
    }

    public static HyperRaftServer createTyped(
            ServerConfig config,
            Map<GroupId, StateMachine> stateMachines,
            CommandCodec codec,
            QueryCodec queryCodec,
            TypedWriteSettings settings,
            ReadSettings readSettings) {
        return ServerAssembler.createTyped(
                config, stateMachines, codec, queryCodec, settings, readSettings);
    }

    /**
     * Assembles a fresh StateMachine per hosted Group and replays its durable
     * committed prefix before the Server can start protocol traffic.
     */
    public static HyperRaftServer createTyped(
            ServerConfig config,
            StateMachineFactory factory,
            CommandCodec codec,
            QueryCodec queryCodec,
            TypedWriteSettings settings,
            ReadSettings readSettings) {
        return ServerAssembler.createTyped(
                config, factory, codec, queryCodec, settings, readSettings);
    }

    public synchronized void start() {
        lifecycle.start();
    }

    public synchronized void stop() {
        lifecycle.stop();
    }

    public boolean running() {
        return lifecycle.running();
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
        return replicas.view();
    }

    public ReplicaRuntime replica(GroupId groupId) {
        return replicas.require(groupId);
    }

    public ReplicaView view(GroupId groupId) {
        return replica(groupId).view();
    }

    public ApplyView applyView(GroupId groupId) {
        return applyCoordinator.view(groupId);
    }

    /**
     * Captures a durable local Snapshot of one complete applied Group state.
     *
     * <p>The returned stage completes after payload and metadata publication
     * and safe log prefix compaction, or with an explicit failure.
     */
    public CompletableFuture<SnapshotDescriptor> captureSnapshot(GroupId groupId) {
        return snapshots.capture(groupId);
    }

    public int pendingWrites(GroupId groupId) {
        return clients.pendingWrites(groupId);
    }

    public int pendingReads(GroupId groupId) {
        return clients.pendingReads(groupId);
    }

    public List<QueryProcessView> queryProcesses(GroupId groupId) {
        return clients.processes(groupId);
    }

    /**
     * Local durable append; the returned entry is not a quorum commit receipt.
     */
    public CompletableFuture<LogEntry> append(GroupId groupId, byte[] payload) {
        return replica(groupId).append(payload);
    }

    @Override
    public synchronized void close() {
        stop();
    }
}

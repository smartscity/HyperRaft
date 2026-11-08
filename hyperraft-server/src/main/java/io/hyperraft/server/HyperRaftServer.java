package io.hyperraft.server;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.observability.diagnostic.NodeDiagnosticSnapshot;
import io.hyperraft.core.membership.model.GroupMembership;
import io.hyperraft.core.membership.model.GroupMembershipConfig;
import io.hyperraft.core.membership.model.CommittedRemoval;
import io.hyperraft.consensus.leadership.ReplicaRole;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.core.state.StateMachine;
import io.hyperraft.core.state.StateMachineFactory;
import io.hyperraft.runtime.config.ReadSettings;
import io.hyperraft.runtime.snapshot.SnapshotService;
import io.hyperraft.runtime.replica.ReplicaRuntime;
import io.hyperraft.runtime.replica.ReplicaView;
import io.hyperraft.runtime.membership.MembershipView;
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
import java.time.Duration;
import java.net.InetSocketAddress;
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
    private final ServerReplicaLifecycle replicaLifecycle;
    private final GovernedHostingStep governance;

    HyperRaftServer(
            ServerConfig config,
            HostedReplicas replicas,
            ApplyCoordinator apply,
            SnapshotService snapshots,
            ClientService clients,
            PeerService peers,
            ServerLifecycle lifecycle,
            ServerReplicaLifecycle replicaLifecycle,
            GovernedHostingStep governance) {
        this.config = config;
        this.replicas = replicas;
        this.applyCoordinator = apply;
        this.snapshots = snapshots;
        this.clients = clients;
        this.peers = peers;
        this.lifecycle = lifecycle;
        this.replicaLifecycle = replicaLifecycle;
        this.governance = governance;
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

    /**
     * Creates fresh typed StateMachines using the configured business codec pair.
     */
    public static HyperRaftServer createTyped(
            ServerConfig config, StateMachineFactory factory) {
        return ServerAssembler.createTyped(config, factory, null, null,
                TypedWriteSettings.defaults(), ReadSettings.defaults());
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

    /**
     * Returns the bound metrics listener address when Observability is active.
     */
    public InetSocketAddress metricsAddress() {
        return lifecycle.metricsAddress();
    }

    /**
     * Returns bounded diagnostics from published Replica views.
     */
    public NodeDiagnosticSnapshot diagnostics() {
        return lifecycle.diagnostics();
    }

    public ServerConfig config() {
        return config;
    }

    /**
     * Returns the serial Node hosting owner; Admin invokes it on its bounded worker.
     */
    public GovernedHostingStep governance() {
        return governance;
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

    /**
     * Durably creates and starts one locally hosted Learner Replica.
     *
     * <p>The caller supplies a validated current voter/learner seed containing
     * this Server as Learner. This local authorization does not add the Node to
     * actual Raft Membership. Repeated calls return the same active Replica;
     * new Group recovery runs before peer and client admission.
     */
    public synchronized ReplicaRuntime ensureReplica(
            GroupId groupId, GroupMembershipConfig seed) {
        if (!lifecycle.running()) {
            throw new IllegalStateException("Server is not running");
        }
        return replicaLifecycle.ensure(groupId, seed);
    }

    /**
     * Durably withdraws a former local Replica after it has observed stable,
     * committed Membership removal and its accepted client work has drained.
     *
     * <p>A lagging source fails closed. A repeated request completes cleanup
     * left after a process or operation interruption.
     */
    public synchronized void destroyReplica(GroupId groupId) {
        if (!lifecycle.running()) {
            throw new IllegalStateException("Server is not running");
        }
        replicaLifecycle.destroy(groupId);
    }

    /**
     * Confirms a removed Node against the current Leader's quorum ReadIndex.
     *
     * <p>The returned precondition is valid only for the observed Stable
     * Membership. A changed Membership or Leader fails the request; a caller
     * must reobserve before retrying cleanup.
     */
    public CompletableFuture<CommittedRemoval> confirmRemoval(
            GroupId groupId, NodeId removedNode, Duration timeout) {
        if (!lifecycle.running()) {
            return CompletableFuture.failedFuture(
                    new IllegalStateException("Server is not running"));
        }
        if (timeout.isNegative() || timeout.isZero()) {
            throw new IllegalArgumentException("timeout");
        }
        ReplicaRuntime replica = replica(groupId);
        long deadline = Math.addExact(System.nanoTime(), timeout.toNanos());
        return replica.readIndex(deadline).thenApply(barrier -> {
            GroupMembership membership = replica.queryMembership();
            ReplicaView view = replica.view();
            if (view.role() != ReplicaRole.LEADER
                    || membership.configurationLogIndex() > barrier) {
                throw new IllegalStateException("Leader removal confirmation changed");
            }
            return new CommittedRemoval(groupId, removedNode, membership,
                    barrier, view.nodeId(), view.currentTerm());
        });
    }

    /**
     * Uses a trusted quorum-confirmed Leader observation to clean a removed
     * local Replica that could not receive its own final Stable entry.
     */
    public synchronized void destroyReplica(GroupId groupId, CommittedRemoval removal) {
        if (!lifecycle.running()) {
            throw new IllegalStateException("Server is not running");
        }
        replicaLifecycle.destroy(groupId, removal);
    }

    /**
     * Submits an embedded typed write through production admission and completion.
     *
     * <p>Success requires committed Apply in the supplied Leader term. Completion
     * runs on the Server result dispatcher, not a State stripe. This skips only
     * client transport; cancellation never rolls back an accepted command.
     */
    public CompletableFuture<io.hyperraft.transport.rpc.WriteResponse> writeLocally(
            GroupId group, long requestId, byte[] payload, long expectedTerm, Duration timeout) {
        return clients.writeLocally(new io.hyperraft.transport.rpc.WriteRequest(
                requestId, config.clusterId(), group, config.node().endpoint(), payload),
                expectedTerm, timeout);
    }

    public ApplyView applyView(GroupId groupId) {
        return applyCoordinator.view(groupId);
    }

    /**
     * Creates an optional caller-owned business lane for result replication.
     *
     * <p>The computation must capture the StateMachine registered for this Group;
     * the codec must be the same application codec used by every replica. The
     * caller drives all its lanes on shared business workers and closes them
     * before stopping this server. No new pool or protocol thread is allocated.
     */
    public <C, S, R> io.hyperraft.runtime.precompute.PrecomputedLane<C, S, R> precomputedLane(
            GroupId groupId, io.hyperraft.runtime.precompute.Precomputation<C, S, R> computation,
            io.hyperraft.transport.codec.CommandCodec codec,
            io.hyperraft.runtime.config.AppendSettings settings) {
        return io.hyperraft.runtime.precompute.PrecomputedLane.<C, S, R>builder()
                .replica(replica(groupId)).apply(applyCoordinator).computation(computation)
                .codec(codec).settings(settings).build();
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

    /**
     * Returns the locally durable Snapshot descriptor, if this Group has one.
     *
     * <p>Administration calls this only on its bounded shared worker.
     */
    public java.util.Optional<SnapshotDescriptor> latestSnapshot(GroupId groupId) {
        return snapshots.latest(groupId);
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

    /**
     * Returns the Group's effective immutable membership for retry reconciliation.
     */
    public GroupMembership queryMembership(GroupId groupId) {
        return replica(groupId).queryMembership();
    }

    /**
     * Returns the Group's effective membership and any local Leader change.
     *
     * <p>The operation part is diagnostic. A caller resolving an ambiguous
     * result should use the effective membership as the authoritative state.
     */
    public MembershipView membershipView(GroupId groupId) {
        return replica(groupId).membershipView();
    }

    /**
     * Asks the Group Leader to add a nonvoting Learner.
     *
     * <p>The returned stage completes after the configuration commits or with
     * a typed Runtime failure. The bounded request runs on the Replica owner.
     */
    public CompletableFuture<GroupMembership> addLearner(GroupId groupId, NodeId target) {
        return replica(groupId).addLearner(target);
    }

    /**
     * Removes a Learner through a committed Stable configuration entry.
     *
     * <p>Completion and ownership match {@link #addLearner(GroupId, NodeId)}.
     */
    public CompletableFuture<GroupMembership> removeLearner(GroupId groupId, NodeId target) {
        return replica(groupId).removeLearner(target);
    }

    /**
     * Promotes a caught-up Learner through Joint Consensus.
     *
     * <p>Completion and ownership match {@link #addLearner(GroupId, NodeId)}.
     */
    public CompletableFuture<GroupMembership> promoteLearner(GroupId groupId, NodeId target) {
        return replica(groupId).promoteLearner(target);
    }

    /**
     * Adds a Voter after Learner staging and a fixed catch-up barrier.
     *
     * <p>Completion and ownership match {@link #addLearner(GroupId, NodeId)}.
     */
    public CompletableFuture<GroupMembership> addVoter(GroupId groupId, NodeId target) {
        return replica(groupId).addVoter(target);
    }

    /**
     * Removes a Voter through Joint Consensus and final Stable commit.
     *
     * <p>Completion and ownership match {@link #addLearner(GroupId, NodeId)}.
     */
    public CompletableFuture<GroupMembership> removeVoter(GroupId groupId, NodeId target) {
        return replica(groupId).removeVoter(target);
    }

    /**
     * Replaces one non-Leader Voter with a staged and caught-up Learner.
     *
     * <p>The Group Replica owns the Joint then Stable transition. A repeated
     * request after timeout must query actual Membership before retrying.
     */
    public CompletableFuture<GroupMembership> replaceVoter(
            GroupId groupId, NodeId source, NodeId target,
            boolean retainSourceAsLearner) {
        return replica(groupId).replaceVoter(source, target, retainSourceAsLearner);
    }

    /**
     * Transfers this Group's leadership to a caught-up retained Voter.
     *
     * <p>Completion requires observing the target as actual Leader. Failure
     * or timeout does not assert that the target stayed or became Leader.
     */
    public CompletableFuture<NodeId> transferLeadership(GroupId groupId, NodeId target) {
        return replica(groupId).transferLeadership(target);
    }

    @Override
    public synchronized void close() {
        stop();
    }
}

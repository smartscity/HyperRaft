package io.hyperraft.runtime.replica;

import io.hyperraft.consensus.election.ElectionState;
import io.hyperraft.consensus.leadership.ReplicaRole;
import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.core.membership.model.GroupMembership;
import io.hyperraft.observability.metric.ReplicaObservation;
import io.hyperraft.runtime.membership.MembershipView;
import io.hyperraft.core.state.SnapshotStateMachine;
import io.hyperraft.replication.leader.ReplicationProgress;
import io.hyperraft.runtime.config.ElectionConfig;
import io.hyperraft.runtime.config.ReadSettings;
import io.hyperraft.runtime.state.ApplyCoordinator;
import io.hyperraft.storage.election.ElectionMetadataStorage;
import io.hyperraft.storage.log.LogStorage;
import io.hyperraft.storage.snapshot.SnapshotStorage;
import io.hyperraft.transport.peer.PeerAdmission;
import io.hyperraft.transport.peer.PeerMessage;
import io.hyperraft.transport.peer.PeerTransport;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;

/**
 * Stable replica facade; protocol state and execution belong to the assembled
 * collaborators.
 */
public final class ReplicaRuntime implements AutoCloseable {
    private final ReplicaAgent agent;
    private final ReplicaObservation observation;

    public ReplicaRuntime(
            ClusterId clusterId,
            GroupId groupId,
            NodeId nodeId,
            GroupMembership membership,
            Map<NodeId, Endpoint> peerEndpoints,
            ElectionConfig config,
            ElectionMetadataStorage metadataStorage,
            LogStorage log,
            PeerTransport transport,
            ApplyCoordinator applyCoordinator) {
        this(
                clusterId,
                groupId,
                nodeId,
                membership,
                peerEndpoints,
                config,
                metadataStorage,
                log,
                transport,
                applyCoordinator,
                ReadSettings.defaults());
    }

    public ReplicaRuntime(
            ClusterId clusterId,
            GroupId groupId,
            NodeId nodeId,
            GroupMembership membership,
            Map<NodeId, Endpoint> peerEndpoints,
            ElectionConfig config,
            ElectionMetadataStorage metadataStorage,
            LogStorage log,
            PeerTransport transport,
            ApplyCoordinator applyCoordinator,
            ReadSettings readSettings) {
        this(clusterId, groupId, nodeId, membership, peerEndpoints, config,
                metadataStorage, log, transport, applyCoordinator, readSettings, null, null);
    }

    /**
     * Assembles optional Snapshot storage and business capability before startup.
     */
    public ReplicaRuntime(
            ClusterId clusterId,
            GroupId groupId,
            NodeId nodeId,
            GroupMembership membership,
            Map<NodeId, Endpoint> peerEndpoints,
            ElectionConfig config,
            ElectionMetadataStorage metadataStorage,
            LogStorage log,
            PeerTransport transport,
            ApplyCoordinator applyCoordinator,
            ReadSettings readSettings,
            SnapshotStorage snapshots,
            SnapshotStateMachine snapshotMachine) {
        this(clusterId, groupId, nodeId, membership, peerEndpoints, config,
                metadataStorage, log, transport, applyCoordinator, readSettings,
                snapshots, snapshotMachine, ReplicaObservation.disabled());
    }

    /**
     * Assembles a Replica with a lifecycle-owned bounded Group observation.
     */
    public ReplicaRuntime(
            ClusterId clusterId,
            GroupId groupId,
            NodeId nodeId,
            GroupMembership membership,
            Map<NodeId, Endpoint> peerEndpoints,
            ElectionConfig config,
            ElectionMetadataStorage metadataStorage,
            LogStorage log,
            PeerTransport transport,
            ApplyCoordinator applyCoordinator,
            ReadSettings readSettings,
            SnapshotStorage snapshots,
            SnapshotStateMachine snapshotMachine,
            ReplicaObservation observation) {
        this(clusterId, groupId, nodeId, membership, peerEndpoints, config, metadataStorage,
                log, transport, applyCoordinator, readSettings, snapshots, snapshotMachine, observation, null);
    }

    /**
     * Binds managed membership admission to one configured Control authority.
     *
     * <p>A null authority preserves unmanaged embedding. A configured authority
     * disables bare membership mutations; normal Raft reconciliation is unchanged.
     */
    public ReplicaRuntime(
            ClusterId clusterId, GroupId groupId, NodeId nodeId, GroupMembership membership,
            Map<NodeId, Endpoint> peerEndpoints, ElectionConfig config,
            ElectionMetadataStorage metadataStorage, LogStorage log, PeerTransport transport,
            ApplyCoordinator applyCoordinator, ReadSettings readSettings,
            SnapshotStorage snapshots, SnapshotStateMachine snapshotMachine,
            ReplicaObservation observation, java.util.UUID governanceAuthority) {
        this(clusterId, groupId, nodeId, membership, peerEndpoints, config, metadataStorage, log,
                transport, applyCoordinator, readSettings, snapshots, snapshotMachine, observation,
                governanceAuthority, -1);
    }

    /**
     * Restores a catalog-owned joining fence before opening any election admission.
     */
    public ReplicaRuntime(
            ClusterId clusterId, GroupId groupId, NodeId nodeId, GroupMembership membership,
            Map<NodeId, Endpoint> peerEndpoints, ElectionConfig config,
            ElectionMetadataStorage metadataStorage, LogStorage log, PeerTransport transport,
            ApplyCoordinator applyCoordinator, ReadSettings readSettings,
            SnapshotStorage snapshots, SnapshotStateMachine snapshotMachine,
            ReplicaObservation observation, java.util.UUID governanceAuthority,
            long admissionAfterConfigurationIndex) {
        this.observation = java.util.Objects.requireNonNull(observation, "observation");
        agent =
                ReplicaAssembler.assemble(
                        new ReplicaTopology(clusterId, groupId, nodeId, membership, peerEndpoints),
                        config,
                        metadataStorage,
                        log,
                        transport,
                        applyCoordinator,
                        readSettings,
                        snapshots,
                        snapshotMachine,
                        observation,
                        governanceAuthority, admissionAfterConfigurationIndex);
    }

    /**
     * Configures bounded replication windows before starting this Replica lifetime.
     *
     * <p>The server composition root uses this before publication. Live changes
     * are rejected so no retained peer request can be discarded by reconfiguration.
     */
    public ReplicaRuntime configureReplication(
            io.hyperraft.runtime.config.ReplicationWindowSettings settings) {
        agent.configureReplication(settings);
        return this;
    }

    /**
     * Configures bounded append admission before the replica starts.
     */
    public ReplicaRuntime configureAppends(io.hyperraft.runtime.config.AppendSettings settings) {
        agent.configureAppends(settings);
        return this;
    }

    public void start(ExecutorService resources) {
        agent.start(resources);
    }

    public PeerAdmission onPeerMessage(PeerMessage message) {
        return agent.receive(message);
    }

    /**
     * Binds the result handle before publication and completes at local durability.
     * Quorum commit and business Apply have separate completion boundaries.
     */
    public CompletableFuture<LogEntry> append(byte[] payload,
            io.hyperraft.runtime.state.WriteApplication application) {
        return agent.append(payload, application);
    }

    /**
     * Admits a prepared result only in the leadership term that computed it.
     *
     * <p>The term fence is checked by the protocol owner before reserving indices,
     * not merely against an ingress view. Completion still means local durability.
     */
    public CompletableFuture<LogEntry> append(byte[] payload,
            io.hyperraft.runtime.state.WriteApplication application, long expectedTerm) {
        if (expectedTerm < 0) {
            throw new IllegalArgumentException("expectedTerm");
        }
        return agent.append(payload, application, expectedTerm);
    }

    public CompletableFuture<LogEntry> append(byte[] payload) {
        return agent.append(payload);
    }

    /**
     * Returns the effective durable membership for reconciliation.
     *
     * <p>An appended configuration may be effective before commitment. The
     * returned immutable value is safe to read outside the Replica dispatcher.
     */
    public GroupMembership queryMembership() {
        return agent.membership();
    }

    /**
     * Returns the effective membership and local Leader operation progress.
     *
     * <p>Operation progress is a read-only observation and is not a second
     * source of membership truth. It may change immediately after this call.
     */
    public MembershipView membershipView() {
        return agent.membershipView();
    }

    /**
     * Reads the last owner-published participation sample with its source age.
     *
     * <p>This method does not access mutable election state, trigger an election
     * or wait for the Replica/State workers.
     */
    public io.hyperraft.transport.rpc.AdminReplicaState stateSample() {
        return agent.stateSample();
    }

    /**
     * Returns the bounded controlled membership ingress, never a mutable membership table.
     */
    public ReplicaGovernance governance() {
        return agent.governance();
    }

    /**
     * Advances the effective membership owner's baseline before Snapshot compaction.
     *
     * <p>Only the Server's Snapshot composition path calls this after a durable
     * Snapshot publication and before removing its covered log prefix.
     */
    public void snapshotBaseline(GroupMembership membership, long index) {
        agent.snapshotBaseline(membership, index);
    }

    /**
     * Reports whether the local follower owns an active Snapshot install.
     */
    public boolean snapshotInstalling() {
        return agent.snapshotInstalling();
    }

    /**
     * Adds a nonvoting replication participant through one committed config entry.
     *
     * <p>The bounded request is executed by the Replica owner. Completion means
     * the configuration committed; leadership loss completes exceptionally and
     * the caller can reconcile an ambiguous result with {@link #queryMembership()}.
     */
    public CompletableFuture<GroupMembership> addLearner(NodeId target) {
        return agent.change(ReplicaInbox.MembershipAction.ADD_LEARNER, target);
    }

    /**
     * Removes a Learner after its Stable configuration entry commits.
     *
     * <p>Execution and failure semantics match {@link #addLearner(NodeId)}.
     */
    public CompletableFuture<GroupMembership> removeLearner(NodeId target) {
        return agent.change(ReplicaInbox.MembershipAction.REMOVE_LEARNER, target);
    }

    /**
     * Promotes a caught-up Learner through Joint then Stable configurations.
     *
     * <p>The fixed catch-up barrier precedes Joint append. Completion and
     * failure semantics match {@link #addLearner(NodeId)}.
     */
    public CompletableFuture<GroupMembership> promoteLearner(NodeId target) {
        return agent.change(ReplicaInbox.MembershipAction.PROMOTE_LEARNER, target);
    }

    /**
     * Adds a Voter, first staging an absent target as a Learner.
     *
     * <p>Catch-up and Joint quorum precede the final Stable commit. Failure
     * semantics match {@link #addLearner(NodeId)}.
     */
    public CompletableFuture<GroupMembership> addVoter(NodeId target) {
        return agent.change(ReplicaInbox.MembershipAction.ADD_VOTER, target);
    }

    /**
     * Removes a Voter through Joint then Stable configurations.
     *
     * <p>A removed local Leader steps down after the final entry commits.
     * Failure semantics match {@link #addLearner(NodeId)}.
     */
    public CompletableFuture<GroupMembership> removeVoter(NodeId target) {
        return agent.change(ReplicaInbox.MembershipAction.REMOVE_VOTER, target);
    }

    /**
     * Replaces one non-Leader Voter with a caught-up Learner through Joint Consensus.
     *
     * <p>The Replica owner stages an absent target as Learner, establishes its
     * own fixed catch-up barrier, then appends Joint and Stable configurations.
     * It rejects removal of the local Leader; callers must transfer leadership
     * before retrying. Completion is the committed Stable membership. Ambiguous
     * outcomes must be reconciled with {@link #queryMembership()}.
     */
    public CompletableFuture<GroupMembership> replaceVoter(
            NodeId source, NodeId target, boolean retainSourceAsLearner) {
        return agent.replaceVoter(source, target, retainSourceAsLearner);
    }

    /**
     * Rejects the obsolete unbound transfer entry point.
     *
     * <p>Use {@link #transfers()} to prepare and execute a single-use ticket.
     * A missing ticket is never synthesized from a cached Leader.
     */
    public CompletableFuture<NodeId> transferLeadership(NodeId target) {
        return agent.transferLeadership(target);
    }

    /**
     * Returns this Replica lifetime's bounded single-attempt transfer entry point.
     */
    public ReplicaTransfers transfers() {
        return agent.transfers();
    }

    /**
     * Admits a Leader-only ReadIndex request; completion never implies apply.
     */
    public CompletableFuture<Long> readIndex(long deadlineNanos) {
        return agent.readIndex(deadlineNanos);
    }

    void routePublications(PublicationLane lane) {
        agent.routePublications(lane);
    }

    /**
     * Lets the serial owner arm an idle follower without exposing its queues.
     */
    boolean armFollower(CompletionBatch events, long horizon) {
        return agent.armFollower(events, horizon);
    }

    /**
     * Checks a coordinated leader's pending storage barrier on its owner.
     */
    boolean armPublication(CompletionBatch events, long horizon) {
        return agent.armPublication(events, horizon);
    }

    boolean step() {
        return stepTurn() != ReplicaTurn.IDLE;
    }

    ReplicaTurn stepTurn() {
        return agent.step();
    }

    /**
     * Gives the serial dispatcher a scheduling hint after an idle pass.
     */
    boolean awaitingFollowerStorage() {
        return agent.awaitingFollowerStorage();
    }

    public ReplicaView view() {
        return agent.view();
    }

    public ReplicaRole role() {
        return view().role();
    }

    public ElectionState electionState() {
        return agent.electionState();
    }

    public boolean running() {
        return agent.running();
    }

    public Optional<LogEntry> entry(long index) {
        return agent.entry(index);
    }

    public ReplicationProgress progress(NodeId peer) {
        return agent.progress(peer);
    }

    /**
     * Stops admission under the agent's lifecycle lock. Receipt callbacks can
     * reenter stop on the dispatcher, so no facade lock may precede that lock.
     */
    public void stop() {
        try {
            agent.stop();
        } finally {
            observation.close();
        }
    }

    /**
     * Stops new protocol work and returns completion of accepted I/O and install cleanup.
     *
     * <p>The Node lifecycle owner awaits this off the dispatcher before deleting
     * files or replacing this lifetime. A synchronous callback may request
     * shutdown but must return to the dispatcher before waiting. Every caller
     * observes the same teardown through an independent, non-owning stage.
     * Future cancellation is not a drain proof.
     */
    public java.util.concurrent.CompletionStage<Void> stopAndDrain() {
        try {
            return agent.stopAndDrain();
        } finally {
            observation.close();
        }
    }

    @Override
    public void close() {
        stop();
    }
}

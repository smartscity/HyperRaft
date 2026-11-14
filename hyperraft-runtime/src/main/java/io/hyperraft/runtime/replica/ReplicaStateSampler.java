package io.hyperraft.runtime.replica;

import io.hyperraft.consensus.election.VotePhase;
import io.hyperraft.consensus.leadership.ReplicaRole;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.membership.model.MembershipDigest;
import io.hyperraft.core.membership.model.StableMembership;
import io.hyperraft.runtime.membership.MembershipView;
import io.hyperraft.runtime.replica.election.ReplicaElection;
import io.hyperraft.runtime.state.ApplyCoordinator;
import io.hyperraft.storage.log.LogStorage;
import io.hyperraft.transport.rpc.AdminReplicaState;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * Samples one Replica's owned protocol facts without changing protocol state.
 *
 * <p>Only the Replica serial owner calls {@link #publish}. HTTP and transport
 * read the immutable publication. Sampling is throttled to ten times per
 * second and allocates no worker or queue per Group.
 */
final class ReplicaStateSampler {
    private final ReplicaTopology topology;
    private final ReplicaElection election;
    private final ReplicaProtocol protocol;
    private final ReplicaLifecycle lifecycle;
    private final LogStorage log;
    private final ApplyCoordinator apply;
    private final ReplicaDiagnostics diagnostics;
    private final UUID incarnation;
    private final UUID applyIncarnation;
    private volatile Publication publication;
    private long revision;
    private boolean participated;
    private long attemptedAt;

    ReplicaStateSampler(ReplicaTopology topology, ReplicaElection election,
                        ReplicaProtocol protocol, ReplicaLifecycle lifecycle,
                        LogStorage log, ApplyCoordinator apply, ReplicaDiagnostics diagnostics,
                        io.hyperraft.core.leadership.ReplicaIncarnation incarnation) {
        this.topology = topology;
        this.election = election;
        this.protocol = protocol;
        this.lifecycle = lifecycle;
        this.log = log;
        this.apply = apply;
        this.diagnostics = diagnostics;
        this.incarnation = incarnation.value();
        this.applyIncarnation = apply.progress(topology.groupId()).incarnation();
        this.participated = topology.membership().contains(topology.nodeId());
    }

    void publish(boolean force) {
        long now = System.nanoTime();
        if (!force && now - attemptedAt < TimeUnit.MILLISECONDS.toNanos(100)) {
            return;
        }
        attemptedAt = now;
        try {
            publication = new Publication(capture(), now);
        } catch (RuntimeException unavailable) {
            // Retain its original age; observation failure never fails the Replica.
        }
    }

    long nextDeadlineNanos() {
        return attemptedAt + TimeUnit.MILLISECONDS.toNanos(100);
    }

    AdminReplicaState sample() {
        Publication value = publication;
        return value == null ? null : value.state().aged(
                TimeUnit.NANOSECONDS.toMillis(Math.max(0, System.nanoTime() - value.atNanos())));
    }

    private AdminReplicaState capture() {
        var membership = protocol.membership();
        var node = topology.nodeId();
        boolean joining = election.joining();
        boolean voter = !joining && membership.isVoter(node);
        boolean learner = !joining && membership.configuration().learners().contains(node);
        participated |= voter || learner;
        AdminReplicaState.Lifecycle life = lifecycle.failure() != null
                ? AdminReplicaState.Lifecycle.FAILED
                : joining ? lifecycle.running() ? AdminReplicaState.Lifecycle.PREPARED
                : AdminReplicaState.Lifecycle.STOPPING
                : !voter && !learner ? participated ? AdminReplicaState.Lifecycle.REMOVED
                : membership.configurationLogIndex() == 0 ? AdminReplicaState.Lifecycle.PREPARED
                : AdminReplicaState.Lifecycle.UNKNOWN
                : lifecycle.running() ? AdminReplicaState.Lifecycle.RUNNING
                : AdminReplicaState.Lifecycle.STOPPING;
        AdminReplicaState.Role role = joining
                ? AdminReplicaState.Role.UNKNOWN : participation(voter, learner);
        long commit = log.commitIndex();
        var applied = apply.progress(topology.groupId());
        if (!applyIncarnation.equals(applied.incarnation()) || applied.appliedIndex() > commit) {
            applied = null;
        }
        var sampledMembership = new AdminReplicaState.Membership(
                membership.configuration() instanceof StableMembership ? "STABLE" : "JOINT",
                membership.configurationLogIndex(), MembershipDigest.of(membership),
                membership.configurationLogIndex() <= commit,
                membership.configuration().voters().stream().map(NodeId::value).sorted().toList(),
                membership.configuration().learners().stream().map(NodeId::value).sorted().toList());
        String readiness = joining ? "JOIN_ADMISSION_PENDING" : readiness(role, applied);
        return new AdminReplicaState(1, topology.clusterId().value(), topology.groupId().value(),
                node.value(), incarnation, ++revision, Instant.now().toString(), 0,
                role, life, election.currentTerm(), id(election.leaderId()), sampledMembership,
                electionSample(), replication(commit), applied,
                readiness.equals("READY") ? AdminReplicaState.Readiness.READY
                        : readiness.equals("READINESS_NOT_SAMPLED")
                        ? AdminReplicaState.Readiness.UNKNOWN : AdminReplicaState.Readiness.NOT_READY,
                readiness);
    }

    private String readiness(AdminReplicaState.Role role, AdminReplicaState.Apply applied) {
        if (role != AdminReplicaState.Role.LEADER) {
            return "NOT_LEADER";
        }
        if (!lifecycle.running()) {
            return "REPLICA_NOT_RUNNING";
        }
        var committed = diagnostics.commitReadiness();
        if (committed == null || committed.term() != election.currentTerm() || applied == null
                || applied.ageMillis() >= 30_000) {
            return "READINESS_NOT_SAMPLED";
        }
        if (!committed.currentTermCommitted()) {
            return "CURRENT_TERM_NOT_COMMITTED";
        }
        if (!applied.status().equals("RUNNING")) {
            return "STATE_NOT_RUNNING";
        }
        return applied.appliedIndex() >= committed.index() ? "READY" : "APPLY_CATCHING_UP";
    }

    private AdminReplicaState.Role participation(boolean voter, boolean learner) {
        if (!voter) {
            return learner ? AdminReplicaState.Role.LEARNER : AdminReplicaState.Role.UNKNOWN;
        }
        if (election.role() == ReplicaRole.LEADER) {
            return AdminReplicaState.Role.LEADER;
        }
        return election.role() == ReplicaRole.CANDIDATE
                ? AdminReplicaState.Role.CANDIDATE : AdminReplicaState.Role.FOLLOWER;
    }

    private AdminReplicaState.Election electionSample() {
        var phase = election.phase() == null ? AdminReplicaState.ElectionPhase.NONE
                : election.phase() == VotePhase.PRE_VOTE ? AdminReplicaState.ElectionPhase.PRE_VOTE
                : election.candidateVotePersisted() ? AdminReplicaState.ElectionPhase.VOTING
                : AdminReplicaState.ElectionPhase.PERSISTING;
        return new AdminReplicaState.Election(phase,
                election.phase() == null ? null : election.roundNumber(),
                id(election.votedFor()), election.roundElapsedMillis());
    }

    private AdminReplicaState.Replication replication(long commit) {
        boolean leader = election.role() == ReplicaRole.LEADER;
        Map<String, Long> matches = new HashMap<>();
        if (leader) {
            for (NodeId peer : protocol.membership().configuration().participants()) {
                if (!peer.equals(topology.nodeId())) {
                    var progress = protocol.progress(peer);
                    if (progress != null && progress.matchIndex() >= 0) {
                        matches.put(peer.value(), progress.matchIndex());
                    }
                }
            }
        }
        Map<String, Long> barriers = new HashMap<>();
        var operation = protocol.membershipView().operation();
        if (leader && operation != null && operation.target() != null
                && operation.phase() == MembershipView.Phase.CATCHING_UP) {
            barriers.put(operation.target().value(), operation.requiredIndex());
        }
        barriers.putAll(protocol.transferBarriers());
        var phase = protocol.snapshotInstalling() ? AdminReplicaState.ReplicationPhase.SNAPSHOT_INSTALLING
                : !leader && election.leaderId() != null
                ? AdminReplicaState.ReplicationPhase.LOG_CATCHING_UP
                : AdminReplicaState.ReplicationPhase.UNKNOWN;
        return new AdminReplicaState.Replication(phase,
                leader ? "NOT_APPLICABLE" : election.leaderId() == null ? "SOURCE_UNKNOWN" : "OBSERVED",
                id(election.leaderId()), election.leaderId() == null ? null : election.currentTerm(),
                commit, log.lastIndex(), matches, barriers,
                AdminReplicaState.Durability.valueOf(log.durability().name()));
    }

    private static String id(NodeId node) {
        return node == null ? null : node.value();
    }

    private record Publication(AdminReplicaState state, long atNanos) {}
}

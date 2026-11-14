package io.hyperraft.runtime.replica.election;

import io.hyperraft.consensus.election.ElectionPolicy;
import io.hyperraft.consensus.election.ElectionState;
import io.hyperraft.consensus.election.Vote;
import io.hyperraft.consensus.election.VotePhase;
import io.hyperraft.consensus.election.VoteResult;
import io.hyperraft.consensus.leadership.ReplicaRole;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.membership.model.GroupMembership;
import io.hyperraft.core.membership.model.StableMembership;
import io.hyperraft.runtime.config.ElectionConfig;
import java.util.Objects;
import java.util.function.Supplier;

import lombok.Getter;
import lombok.experimental.Accessors;

/**
 * Dispatcher-confined election state machine. Runtime persists term/vote changes before sending
 * grants or formal requests, and coordinates replication on transitions.
 */
public final class ReplicaElection {
    private final NodeId localNode;
    private final Supplier<GroupMembership> membership;
    private final ElectionDeadline deadline;
    private final java.util.function.BooleanSupplier admitted;
    private final ElectionPolicy policy = new ElectionPolicy();

    private ReplicaRole role = ReplicaRole.FOLLOWER;

    @Getter
    @Accessors(fluent = true)
    private long currentTerm;

    @Getter
    @Accessors(fluent = true)
    private NodeId votedFor;

    @Getter
    @Accessors(fluent = true)
    private NodeId leaderId;

    @Getter
    @Accessors(fluent = true)
    private long roundNumber;

    private ElectionRound round;

    /**
     * Projects candidacy from the existing durable formal election round.
     *
     * <p>PreVote and an unpersisted self-vote remain FOLLOWER. The round owns
     * candidacy, so no second mutable candidate flag or role transition is
     * needed. The dispatcher publishes this view after persistence completes.
     */
    public ReplicaRole role() {
        return candidateVotePersisted() ? ReplicaRole.CANDIDATE : role;
    }

    public ReplicaElection(NodeId localNode, GroupMembership membership, ElectionConfig config) {
        this(localNode, () -> membership, config);
    }

    /**
     * Reads the log-backed effective configuration for each protocol decision.
     */
    public ReplicaElection(NodeId localNode, Supplier<GroupMembership> membership,
                           ElectionConfig config) {
        this(localNode, membership, config, () -> true);
    }

    /**
     * Applies a lifecycle-owned joining fence before any local voting or campaign.
     */
    public ReplicaElection(NodeId localNode, Supplier<GroupMembership> membership,
                           ElectionConfig config, java.util.function.BooleanSupplier admitted) {
        this.admitted = Objects.requireNonNull(admitted, "admitted");
        this.localNode = localNode;
        this.membership = Objects.requireNonNull(membership, "membership");
        this.deadline = new ElectionDeadline(config);
    }

    public void restore(long term, NodeId vote) {
        currentTerm = term;
        votedFor = vote;
        follow(null);
    }

    public void beginPreVote() {
        if (role != ReplicaRole.FOLLOWER) {
            throw new IllegalStateException("only a follower can begin pre-vote");
        }
        if (!isVoter(localNode)) {
            throw new IllegalStateException("learner or removed member cannot campaign");
        }
        roundNumber++;
        round = new ElectionRound(membership.get(), localNode, VotePhase.PRE_VOTE,
                currentTerm + 1);
        leaderId = null;
        deadline.reset();
    }

    public boolean beginFormalElection() {
        if (!isVoter(localNode) || phase() != VotePhase.PRE_VOTE || !round.uses(membership.get())
                || !round.hasQuorum() || round.term() <= currentTerm) {
            return false;
        }
        currentTerm = round.term();
        votedFor = localNode;
        leaderId = null;
        round = new ElectionRound(membership.get(), localNode, VotePhase.ELECTION, currentTerm);
        deadline.reset();
        return true;
    }

    /**
     * Checks a Leader-requested election against the current effective rule.
     *
     * <p>Only a follower of the sender at the same term, with a committed
     * Stable voter configuration, may bypass the usual PreVote delay.
     */
    public boolean canAcceptTransfer(NodeId source, long term, long committedIndex) {
        GroupMembership actual = membership.get();
        return role == ReplicaRole.FOLLOWER && source != null
                && source.equals(leaderId) && term == currentTerm
                && actual.configuration() instanceof StableMembership
                && actual.configurationLogIndex() <= committedIndex
                && actual.isVoter(source) && isVoter(localNode);
    }

    /**
     * Starts a formal election after a verified TimeoutNow trigger.
     *
     * <p>The caller persists the new term and self-vote before sending any
     * Vote request or treating the candidate as elected.
     */
    public void beginTransferElection() {
        if (role != ReplicaRole.FOLLOWER || !isVoter(localNode)) {
            throw new IllegalStateException("only a voter follower can accept transfer");
        }
        currentTerm = Math.addExact(currentTerm, 1);
        votedFor = localNode;
        leaderId = null;
        roundNumber++;
        round = new ElectionRound(membership.get(), localNode,
                VotePhase.ELECTION, currentTerm);
        deadline.reset();
    }

    public Vote request(long lastLogIndex, long lastLogTerm) {
        if (round == null) {
            throw new IllegalStateException("no active election round");
        }
        return new Vote(round.term(), localNode, lastLogIndex, lastLogTerm, round.phase());
    }

    public void track(NodeId peer, long requestId) {
        if (round == null) {
            throw new IllegalStateException("no active election round");
        }
        round.track(peer, requestId);
    }

    public boolean record(NodeId peer, long requestId, VoteResult result) {
        return isVoter(localNode) && round != null && round.uses(membership.get())
                && round.record(peer, requestId, result, currentTerm)
                && round.hasQuorum();
    }

    public boolean hasQuorum() {
        return isVoter(localNode) && round != null && round.uses(membership.get()) && round.hasQuorum();
    }

    /**
     * Promotes only the current configuration's quorum after the self-vote is durable.
     *
     * <p>The owner enforces this boundary independently of the persistence flow's
     * callback ordering, including elections with a single voter.
     */
    public boolean becomeLeader() {
        if (!isVoter(localNode) || phase() != VotePhase.ELECTION || !round.uses(membership.get())
                || !round.durable() || !round.hasQuorum()) {
            return false;
        }
        role = ReplicaRole.LEADER;
        leaderId = localNode;
        round = null;
        return true;
    }

    public boolean advanceTerm(long term) {
        if (term <= currentTerm) {
            return false;
        }
        currentTerm = term;
        votedFor = null;
        follow(null);
        return true;
    }

    public void follow(NodeId leader) {
        role = ReplicaRole.FOLLOWER;
        leaderId = leader;
        round = null;
        deadline.reset();
    }

    public boolean evaluate(Vote vote, long lastLogIndex, long lastLogTerm) {
        if (vote.phase() == VotePhase.PRE_VOTE
                && (role == ReplicaRole.LEADER
                        || ((leaderId != null || phase() == VotePhase.ELECTION)
                                && !deadline.expired(System.nanoTime())))) {
            return false;
        }
        return isVoter(localNode)
                && policy.evaluate(vote, snapshot(lastLogIndex, lastLogTerm), membership.get());
    }

    /**
     * Returns whether the accepted vote changed durable metadata.
     */
    public boolean grant(NodeId candidate) {
        if (!isVoter(localNode) || !isVoter(candidate)) {
            throw new IllegalArgumentException("candidate is not a voter");
        }
        if (votedFor != null && !votedFor.equals(candidate)) {
            throw new IllegalStateException("cannot vote twice in the same term");
        }
        boolean changed = votedFor == null;
        votedFor = candidate;
        deadline.reset();
        return changed;
    }

    /**
     * Start the response interval when the durable vote can become visible to
     * peers.
     */
    public void votePersisted() {
        if (votedFor == null) {
            throw new IllegalStateException("no vote was persisted");
        }
        deadline.reset();
        if (round != null && round.phase() == VotePhase.ELECTION
                && round.term() == currentTerm && localNode.equals(votedFor)) {
            round.selfVotePersisted();
        }
    }

    /**
     * Reports the current round's durable self-vote boundary for read-only projection.
     */
    public boolean candidateVotePersisted() {
        return round != null && round.phase() == VotePhase.ELECTION
                && round.term() == currentTerm && round.durable();
    }

    /**
     * Returns the local elapsed time of the active round, without a cross-node clock.
     */
    public Long roundElapsedMillis() {
        return round == null ? null : round.elapsedMillis();
    }

    /**
     * Resume waiting for leader contact after an accepted replication becomes
     * durable.
     */
    public void replicationPersisted() {
        if (role != ReplicaRole.FOLLOWER || leaderId == null) {
            throw new IllegalStateException("no follower replication was accepted");
        }
        deadline.reset();
    }

    /**
     * Returns only an election timeout eligible under the existing role/voter rule.
     */
    public long nextDeadlineNanos() {
        return role == ReplicaRole.FOLLOWER && isVoter(localNode)
                ? deadline.expiresAt() : Long.MAX_VALUE;
    }

    public boolean expired(long now) {
        return role == ReplicaRole.FOLLOWER && isVoter(localNode) && deadline.expired(now);
    }

    public ElectionState snapshot(long lastLogIndex, long lastLogTerm) {
        return new ElectionState(
                currentTerm, votedFor, lastLogIndex, lastLogTerm, phase() == VotePhase.ELECTION);
    }

    public VotePhase phase() {
        return round == null ? null : round.phase();
    }

    /**
     * Exposes the admission fence independently of historical membership for state projection.
     */
    public boolean joining() {
        return !admitted.getAsBoolean();
    }

    public boolean isVoter(NodeId node) {
        return (!localNode.equals(node) || admitted.getAsBoolean()) && membership.get().isVoter(node);
    }
}

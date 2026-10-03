package io.hyperraft.runtime.replica.election;

import io.hyperraft.consensus.election.ElectionPolicy;
import io.hyperraft.consensus.election.ElectionState;
import io.hyperraft.consensus.election.Vote;
import io.hyperraft.consensus.election.VotePhase;
import io.hyperraft.consensus.election.VoteResult;
import io.hyperraft.consensus.leadership.ReplicaRole;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.membership.model.Membership;
import io.hyperraft.runtime.config.ElectionConfig;

import lombok.Getter;
import lombok.experimental.Accessors;

/**
 * Dispatcher-confined election state machine. Runtime persists term/vote changes before sending
 * grants or formal requests, and coordinates replication on transitions.
 */
public final class ReplicaElection {
    private final NodeId localNode;
    private final Membership membership;
    private final ElectionDeadline deadline;
    private final ElectionPolicy policy = new ElectionPolicy();

    @Getter
    @Accessors(fluent = true)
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

    public ReplicaElection(NodeId localNode, Membership membership, ElectionConfig config) {
        this.localNode = localNode;
        this.membership = membership;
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
        roundNumber++;
        round = new ElectionRound(membership, localNode, VotePhase.PRE_VOTE, currentTerm + 1);
        leaderId = null;
        deadline.reset();
    }

    public boolean beginFormalElection() {
        if (phase() != VotePhase.PRE_VOTE || !round.hasQuorum() || round.term() <= currentTerm) {
            return false;
        }
        currentTerm = round.term();
        votedFor = localNode;
        leaderId = null;
        round = new ElectionRound(membership, localNode, VotePhase.ELECTION, currentTerm);
        deadline.reset();
        return true;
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
        return round != null
                && round.record(peer, requestId, result, currentTerm)
                && round.hasQuorum();
    }

    public boolean hasQuorum() {
        return round != null && round.hasQuorum();
    }

    public boolean becomeLeader() {
        if (phase() != VotePhase.ELECTION || !round.hasQuorum()) {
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
        return policy.evaluate(vote, snapshot(lastLogIndex, lastLogTerm), membership);
    }

    /**
     * Returns whether the accepted vote changed durable metadata.
     */
    public boolean grant(NodeId candidate) {
        if (!membership.isVoter(candidate)) {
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

    public boolean expired(long now) {
        return role == ReplicaRole.FOLLOWER && deadline.expired(now);
    }

    public ElectionState snapshot(long lastLogIndex, long lastLogTerm) {
        return new ElectionState(
                currentTerm, votedFor, lastLogIndex, lastLogTerm, phase() == VotePhase.ELECTION);
    }

    public VotePhase phase() {
        return round == null ? null : round.phase();
    }
}

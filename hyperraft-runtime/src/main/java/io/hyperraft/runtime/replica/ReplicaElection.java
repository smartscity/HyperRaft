package io.hyperraft.runtime.replica;

import io.hyperraft.consensus.election.ElectionPolicy;
import io.hyperraft.consensus.election.ElectionState;
import io.hyperraft.consensus.election.Vote;
import io.hyperraft.consensus.election.VotePhase;
import io.hyperraft.consensus.election.VoteResult;
import io.hyperraft.consensus.leadership.ReplicaRole;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.membership.model.Membership;
import io.hyperraft.runtime.config.ElectionConfig;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Dispatcher-confined election state machine. Runtime persists term/vote changes
 * before sending grants or formal requests, and coordinates replication on transitions.
 */
final class ReplicaElection {
    private final NodeId localNode;
    private final Membership membership;
    private final ElectionConfig config;
    private final ElectionPolicy policy = new ElectionPolicy();
    private ReplicaRole role = ReplicaRole.FOLLOWER;
    private long currentTerm;
    private NodeId votedFor;
    private NodeId leaderId;
    private long roundNumber;
    private ElectionRound round;
    private long deadlineNanos;

    ReplicaElection(NodeId localNode, Membership membership, ElectionConfig config) {
        this.localNode = localNode;
        this.membership = membership;
        this.config = config;
    }

    void restore(long term, NodeId vote) {
        currentTerm = term;
        votedFor = vote;
        follow(null);
    }

    void beginPreVote() {
        if (role != ReplicaRole.FOLLOWER) {
            throw new IllegalStateException("only a follower can begin pre-vote");
        }
        roundNumber++;
        round = new ElectionRound(membership, localNode, VotePhase.PRE_VOTE,
                currentTerm + 1);
        leaderId = null;
        resetDeadline();
    }

    boolean beginFormalElection() {
        if (phase() != VotePhase.PRE_VOTE || !round.hasQuorum()
                || round.term() <= currentTerm) {
            return false;
        }
        currentTerm = round.term();
        votedFor = localNode;
        leaderId = null;
        round = new ElectionRound(membership, localNode, VotePhase.ELECTION, currentTerm);
        resetDeadline();
        return true;
    }

    Vote request(long lastLogIndex, long lastLogTerm) {
        if (round == null) {
            throw new IllegalStateException("no active election round");
        }
        return new Vote(round.term(), localNode, lastLogIndex, lastLogTerm, round.phase());
    }

    void track(NodeId peer, long requestId) {
        if (round == null) {
            throw new IllegalStateException("no active election round");
        }
        round.track(peer, requestId);
    }

    boolean record(NodeId peer, long requestId, VoteResult result) {
        return round != null && round.record(peer, requestId, result, currentTerm)
                && round.hasQuorum();
    }

    boolean hasQuorum() {
        return round != null && round.hasQuorum();
    }

    boolean becomeLeader() {
        if (phase() != VotePhase.ELECTION || !round.hasQuorum()) {
            return false;
        }
        role = ReplicaRole.LEADER;
        leaderId = localNode;
        round = null;
        return true;
    }

    boolean advanceTerm(long term) {
        if (term <= currentTerm) {
            return false;
        }
        currentTerm = term;
        votedFor = null;
        follow(null);
        return true;
    }

    void follow(NodeId leader) {
        role = ReplicaRole.FOLLOWER;
        leaderId = leader;
        round = null;
        resetDeadline();
    }

    boolean evaluate(Vote vote, long lastLogIndex, long lastLogTerm) {
        if (vote.phase() == VotePhase.PRE_VOTE
                && (role == ReplicaRole.LEADER
                || (leaderId != null && System.nanoTime() < deadlineNanos))) {
            return false;
        }
        return policy.evaluate(vote, snapshot(lastLogIndex, lastLogTerm), membership);
    }

    /** Returns whether the accepted vote changed durable metadata. */
    boolean grant(NodeId candidate) {
        if (!membership.isVoter(candidate)) {
            throw new IllegalArgumentException("candidate is not a voter");
        }
        if (votedFor != null && !votedFor.equals(candidate)) {
            throw new IllegalStateException("cannot vote twice in the same term");
        }
        boolean changed = votedFor == null;
        votedFor = candidate;
        resetDeadline();
        return changed;
    }

    boolean expired(long now) {
        return role == ReplicaRole.FOLLOWER && now >= deadlineNanos;
    }

    ElectionState snapshot(long lastLogIndex, long lastLogTerm) {
        return new ElectionState(currentTerm, votedFor, lastLogIndex, lastLogTerm,
                phase() == VotePhase.ELECTION);
    }

    private void resetDeadline() {
        deadlineNanos = System.nanoTime() + ThreadLocalRandom.current().nextLong(
                config.timeoutMin().toNanos(), config.timeoutMax().toNanos());
    }

    ReplicaRole role() {
        return role;
    }

    long currentTerm() {
        return currentTerm;
    }

    NodeId votedFor() {
        return votedFor;
    }

    NodeId leaderId() {
        return leaderId;
    }

    long roundNumber() {
        return roundNumber;
    }

    VotePhase phase() {
        return round == null ? null : round.phase();
    }
}

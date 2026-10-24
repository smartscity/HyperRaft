package io.hyperraft.runtime.replica.election;

import io.hyperraft.consensus.commit.Quorum;
import io.hyperraft.consensus.election.VotePhase;
import io.hyperraft.consensus.election.VoteResult;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.membership.model.GroupMembership;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * One election phase; request correlation and distinct-voter quorum share one
 * owner.
 */
final class ElectionRound {
    private final GroupMembership membership;
    private final VotePhase phase;
    private final long term;
    private final Map<NodeId, Long> requests = new HashMap<>();
    private final Set<NodeId> granted = new HashSet<>();
    private boolean selfVotePersisted;
    private final long startedNanos = System.nanoTime();

    ElectionRound(GroupMembership membership, NodeId localNode, VotePhase phase, long term) {
        if (!membership.isVoter(localNode)) {
            throw new IllegalArgumentException("local node is not a voter");
        }
        this.membership = membership;
        this.phase = phase;
        this.term = term;
        granted.add(localNode);
    }

    void track(NodeId peer, long requestId) {
        if (!membership.isVoter(peer)
                || granted.contains(peer)
                || requests.putIfAbsent(peer, requestId) != null) {
            throw new IllegalArgumentException("vote request requires an uncounted voter");
        }
    }

    boolean record(NodeId peer, long requestId, VoteResult result, long currentTerm) {
        Long expected = requests.get(peer);
        if (expected == null
                || expected.longValue() != requestId
                || result.term() > currentTerm
                || (phase == VotePhase.ELECTION
                        && (term != currentTerm || result.term() != currentTerm))) {
            return false;
        }
        requests.remove(peer);
        return result.granted() && granted.add(peer);
    }

    boolean hasQuorum() {
        return Quorum.reached(membership, granted);
    }

    VotePhase phase() {
        return phase;
    }

    long term() {
        return term;
    }

    boolean uses(GroupMembership current) {
        return membership.equals(current);
    }

    void selfVotePersisted() {
        selfVotePersisted = true;
    }

    boolean durable() {
        return selfVotePersisted;
    }

    long elapsedMillis() {
        return java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(
                Math.max(0, System.nanoTime() - startedNanos));
    }
}

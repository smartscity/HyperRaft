package io.hyperraft.runtime.replica;

import io.hyperraft.consensus.leadership.ReplicaRole;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.observability.metric.RaftObservation;
import io.hyperraft.runtime.failure.RuntimeFailure.Reason;
import io.hyperraft.runtime.replica.election.ReplicaElection;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

/**
 * The single collaboration boundary for term/role changes and leadership-scoped
 * work.
 */
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
final class RoleTransitionFlow {
    private final ReplicaElection election;
    private final ReplicaStorage storage;
    private final LeaderReplicationFlow leader;
    private final ReplicaReads reads;
    private final Runnable publish;
    private final RaftObservation observation;

    void higherTerm(long term, Runnable afterPersistence) {
        if (stageHigherTerm(term)) {
            storage.saveElection(election, afterPersistence);
        }
    }

    /**
     * Caller must persist the staged term, optionally with a vote, before any
     * protocol reply.
     */
    boolean stageHigherTerm(long term) {
        boolean wasLeader = election.role() == ReplicaRole.LEADER;
        boolean wasCandidate = election.phase() == io.hyperraft.consensus.election.VotePhase.ELECTION;
        if (!election.advanceTerm(term)) {
            return false;
        }
        reads.invalidate(Reason.LEADERSHIP_CHANGED);
        leader.stop();
        publish.run();
        if (wasLeader) {
            observation.higherTermStepdown();
        } else if (wasCandidate) {
            observation.electionLost();
        }
        return true;
    }

    void follow(NodeId leaderId) {
        boolean wasLeader = election.role() == ReplicaRole.LEADER;
        boolean wasCandidate = election.phase() == io.hyperraft.consensus.election.VotePhase.ELECTION;
        boolean newLeader = leaderId != null && !leaderId.equals(election.leaderId());
        if (wasLeader) {
            reads.invalidate(Reason.LEADERSHIP_CHANGED);
        }
        election.follow(leaderId);
        leader.stop();
        publish.run();
        if (wasLeader) {
            observation.leaderConflictStepdown();
        } else if (wasCandidate) {
            observation.electionLost();
        }
        if (newLeader) {
            observation.newLeaderObserved();
        }
    }

    void elected() {
        if (!election.becomeLeader()) {
            return;
        }
        publish.run();
        leader.start();
        observation.electionWon();
    }
}

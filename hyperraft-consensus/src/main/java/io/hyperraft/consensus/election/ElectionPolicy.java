package io.hyperraft.consensus.election;

import io.hyperraft.core.membership.model.Membership;
import io.hyperraft.core.membership.model.GroupMembership;

public final class ElectionPolicy {
    public boolean evaluate(Vote vote, ElectionState state, Membership membership) {
        return evaluate(vote, state, membership.asGroupMembership());
    }

    /**
     * Applies the current effective voter eligibility and Raft log freshness rule.
     */
    public boolean evaluate(Vote vote, ElectionState state, GroupMembership membership) {
        if (!membership.isVoter(vote.candidateId())) {
            return false;
        }
        boolean fresh = vote.lastLogTerm() > state.lastLogTerm()
                || (vote.lastLogTerm() == state.lastLogTerm()
                        && vote.lastLogIndex() >= state.lastLogIndex());
        if (!fresh) {
            return false;
        }
        if (vote.phase() == VotePhase.PRE_VOTE) {
            return vote.term() > state.currentTerm();
        }
        return vote.term() == state.currentTerm()
                && (state.votedFor() == null || state.votedFor().equals(vote.candidateId()));
    }
}

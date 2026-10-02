package io.hyperraft.consensus.election;

import io.hyperraft.core.identity.NodeId;

public record ElectionState(
        long currentTerm,
        NodeId votedFor,
        long lastLogIndex,
        long lastLogTerm,
        boolean formalElectionInProgress
) {
    public ElectionState {
        if (currentTerm < 0 || lastLogIndex < 0 || lastLogTerm < 0) {
            throw new IllegalArgumentException("negative election state");
        }
    }

    public static ElectionState initial() {
        return new ElectionState(0, null, 0, 0, false);
    }
}

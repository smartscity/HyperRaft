package io.hyperraft.consensus.election;

import io.hyperraft.core.identity.NodeId;
import java.util.Objects;

public record Vote(long term, NodeId candidateId, long lastLogIndex,
                   long lastLogTerm, VotePhase phase) {
    public Vote {
        Objects.requireNonNull(candidateId, "candidateId");
        Objects.requireNonNull(phase, "phase");
        if (term < 1 || lastLogIndex < 0 || lastLogTerm < 0) {
            throw new IllegalArgumentException("invalid vote");
        }
    }
}

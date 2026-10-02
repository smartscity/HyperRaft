package io.hyperraft.storage.election;

import io.hyperraft.core.identity.NodeId;

public record ElectionMetadata(long currentTerm, NodeId votedFor) {
    public ElectionMetadata {
        if (currentTerm < 0) {
            throw new IllegalArgumentException("currentTerm");
        }
    }
}

package io.hyperraft.core.protocol;

import io.hyperraft.core.identity.NodeId;
import java.util.Objects;

public record Replication(long term, NodeId leaderId, long prevLogIndex,
                          long prevLogTerm, long leaderCommit, byte[] entries) {
    public Replication {
        Objects.requireNonNull(leaderId, "leaderId");
        Objects.requireNonNull(entries, "entries");
        if (term < 0 || prevLogIndex < 0 || prevLogTerm < 0 || leaderCommit < 0
                || entries.length != 0) {
            throw new IllegalArgumentException("MVP supports empty Replication only");
        }
        entries = entries.clone();
    }

    @Override
    public byte[] entries() {
        return entries.clone();
    }
}

package io.hyperraft.core.protocol;

import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.log.LogEntry;
import java.util.List;
import java.util.Objects;

public record Replication(long term, NodeId leaderId, long prevLogIndex,
                          long prevLogTerm, long leaderCommit, List<LogEntry> entries) {
    public Replication {
        Objects.requireNonNull(leaderId, "leaderId");
        Objects.requireNonNull(entries, "entries");
        if (term < 0 || prevLogIndex < 0 || prevLogTerm < 0 || leaderCommit < 0
                || (prevLogIndex == 0 && prevLogTerm != 0)) {
            throw new IllegalArgumentException("invalid Replication position");
        }
        entries = List.copyOf(entries);
        long expected = prevLogIndex + 1;
        for (LogEntry entry : entries) {
            if (entry.index() != expected++ || entry.term() > term) {
                throw new IllegalArgumentException("noncontiguous or future-term entries");
            }
        }
    }

    /**
     * Keeps the pre-replication heartbeat call sites source compatible.
     */
    public Replication(long term, NodeId leaderId, long prevLogIndex,
                       long prevLogTerm, long leaderCommit, byte[] emptyEntries) {
        this(term, leaderId, prevLogIndex, prevLogTerm, leaderCommit,
                requireEmpty(emptyEntries));
    }

    private static List<LogEntry> requireEmpty(byte[] entries) {
        if (entries == null || entries.length != 0) {
            throw new IllegalArgumentException("legacy heartbeat entries must be empty");
        }
        return List.of();
    }
}

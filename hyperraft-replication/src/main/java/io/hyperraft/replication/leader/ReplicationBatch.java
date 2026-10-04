package io.hyperraft.replication.leader;

import io.hyperraft.core.log.LogEntry;
import io.hyperraft.storage.log.LogStorage;

import java.util.ArrayList;
import java.util.List;

/**
 * Bounded batch policy. One legal entry is always allowed so a peer can make
 * progress.
 */
final class ReplicationBatch {
    private static final int MAX_ENTRIES = 32;
    private static final int MAX_BYTES = 48 * 1024;

    List<LogEntry> from(LogStorage log, long nextIndex) {
        if (nextIndex <= log.boundaryIndex() || nextIndex > log.lastIndex()) {
            return List.of();
        }
        long through = Math.min(log.lastIndex(), nextIndex + MAX_ENTRIES - 1);
        List<LogEntry> candidates;
        try {
            candidates = log.entries(nextIndex, through);
        } catch (IllegalArgumentException changedBoundary) {
            if (nextIndex <= log.boundaryIndex() || through > log.lastIndex()) {
                return List.of();
            }
            throw changedBoundary;
        }
        List<LogEntry> entries = new ArrayList<>();
        int bytes = 0;
        for (LogEntry entry : candidates) {
            int size = entry.payloadLength() + 21;
            if (!entries.isEmpty() && bytes + size > MAX_BYTES) {
                break;
            }
            entries.add(entry);
            bytes += size;
        }
        return List.copyOf(entries);
    }
}

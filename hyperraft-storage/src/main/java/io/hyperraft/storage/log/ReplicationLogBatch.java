package io.hyperraft.storage.log;

import io.hyperraft.core.log.LogEntry;
import java.util.List;

/**
 * Immutable, contiguous durable entries and their matching prefix identity.
 *
 * <p>The storage owner validates the generation at capture. Runtime must not
 * retain this view across destructive mutation or leadership transitions.
 */
public record ReplicationLogBatch(long previousIndex, long previousTerm, List<LogEntry> entries) {
    public ReplicationLogBatch {
        entries = List.copyOf(entries);
        if (previousIndex < 0 || previousTerm < 0 || entries.isEmpty()) {
            throw new IllegalArgumentException("invalid replication view");
        }
        long expected = previousIndex + 1;
        for (LogEntry entry : entries) {
            if (entry.index() != expected++) {
                throw new IllegalArgumentException("noncontiguous replication view");
            }
        }
    }
}

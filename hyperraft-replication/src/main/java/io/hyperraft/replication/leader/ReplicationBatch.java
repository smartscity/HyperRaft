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
        List<LogEntry> entries = new ArrayList<>();
        int bytes = 0;
        for (long index = nextIndex;
                index <= log.lastIndex() && entries.size() < MAX_ENTRIES;
                index++) {
            LogEntry entry = log.entry(index).orElseThrow();
            int size = entry.payload().length + 21;
            if (!entries.isEmpty() && bytes + size > MAX_BYTES) {
                break;
            }
            entries.add(entry);
            bytes += size;
        }
        return List.copyOf(entries);
    }
}

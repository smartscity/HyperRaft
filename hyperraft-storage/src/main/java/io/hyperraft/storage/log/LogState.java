package io.hyperraft.storage.log;

import io.hyperraft.core.log.LogEntry;
import java.util.List;

/**
 * Validated legacy image decoded solely for one-time segmented migration.
 */
record LogState(long boundaryIndex, long boundaryTerm, List<LogEntry> entries,
                long commitIndex) {
    LogState {
        entries = List.copyOf(entries);
        if (boundaryIndex < 0 || boundaryTerm < 0
                || (boundaryIndex == 0 && boundaryTerm != 0)
                || commitIndex < boundaryIndex
                || commitIndex > boundaryIndex + entries.size()) {
            throw new IllegalArgumentException("invalid legacy log boundary or commit index");
        }
        long previousTerm = boundaryTerm;
        for (int offset = 0; offset < entries.size(); offset++) {
            LogEntry entry = entries.get(offset);
            if (entry.index() != boundaryIndex + offset + 1
                    || entry.term() < previousTerm) {
                throw new IllegalArgumentException("noncontiguous or decreasing legacy log term");
            }
            previousTerm = entry.term();
        }
    }

    long lastIndex() {
        return boundaryIndex + entries.size();
    }
}

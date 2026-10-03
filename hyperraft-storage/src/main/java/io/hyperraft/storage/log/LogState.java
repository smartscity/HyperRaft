package io.hyperraft.storage.log;

import io.hyperraft.core.log.LogEntry;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Immutable contiguous log image. Every mutation preserves the committed
 * prefix.
 */
record LogState(List<LogEntry> entries, long commitIndex) {
    LogState {
        entries = List.copyOf(entries);
        if (commitIndex < 0 || commitIndex > entries.size()) {
            throw new IllegalArgumentException("invalid commit index");
        }
    }

    Optional<LogEntry> entry(long index) {
        return index >= 1 && index <= entries.size()
                ? Optional.of(entries.get(Math.toIntExact(index - 1)))
                : Optional.empty();
    }

    List<LogEntry> range(long fromInclusive, long toInclusive) {
        if (fromInclusive < 1 || toInclusive < fromInclusive - 1 || toInclusive > entries.size()) {
            throw new IllegalArgumentException("invalid log range");
        }
        return toInclusive < fromInclusive
                ? List.of()
                : entries.subList(Math.toIntExact(fromInclusive - 1), Math.toIntExact(toInclusive));
    }

    long lastTerm() {
        return entries.isEmpty() ? 0 : entries.getLast().term();
    }

    LogState append(List<LogEntry> added) {
        return replaceSuffix(entries.size(), added, commitIndex);
    }

    LogState truncate(long lastIndexKept) {
        return replaceSuffix(lastIndexKept, List.of(), commitIndex);
    }

    LogState commit(long index) {
        if (index < commitIndex) {
            throw new IllegalArgumentException("commit index cannot decrease");
        }
        return new LogState(entries, index);
    }

    LogState replaceSuffix(long lastIndexKept, List<LogEntry> replacement, long committed) {
        if (lastIndexKept < commitIndex
                || lastIndexKept > entries.size()
                || committed < commitIndex) {
            throw new IllegalArgumentException("unsafe suffix replacement");
        }
        ArrayList<LogEntry> updated =
                new ArrayList<>(entries.subList(0, Math.toIntExact(lastIndexKept)));
        for (LogEntry entry : replacement) {
            Objects.requireNonNull(entry, "entry");
            if (entry.index() != updated.size() + 1
                    || entry.payload().length > LogFileCodec.MAX_ENTRY_BYTES) {
                throw new IllegalArgumentException("noncontiguous or oversized LogEntry");
            }
            updated.add(entry);
        }
        return new LogState(updated, committed);
    }
}

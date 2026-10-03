package io.hyperraft.storage.log;

import io.hyperraft.core.log.LogEntry;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Immutable contiguous retained suffix with a durable logical snapshot boundary.
 *
 * <p>The boundary is the term at the last compacted index. Every mutation
 * preserves committed history and keeps indices meaningful after compaction.
 */
record LogState(long boundaryIndex, long boundaryTerm, List<LogEntry> entries,
                long commitIndex) {
    LogState {
        entries = List.copyOf(entries);
        if (boundaryIndex < 0 || boundaryTerm < 0
                || (boundaryIndex == 0 && boundaryTerm != 0)
                || commitIndex < boundaryIndex
                || commitIndex > boundaryIndex + entries.size()) {
            throw new IllegalArgumentException("invalid log boundary or commit index");
        }
        long previousTerm = boundaryTerm;
        for (int offset = 0; offset < entries.size(); offset++) {
            LogEntry entry = entries.get(offset);
            if (entry.index() != boundaryIndex + offset + 1 || entry.term() < previousTerm) {
                throw new IllegalArgumentException("noncontiguous or decreasing log term");
            }
            previousTerm = entry.term();
        }
    }

    LogState(List<LogEntry> entries, long commitIndex) {
        this(0, 0, entries, commitIndex);
    }

    long lastIndex() {
        return boundaryIndex + entries.size();
    }

    long firstRetainedIndex() {
        return boundaryIndex + 1;
    }

    Optional<LogEntry> entry(long index) {
        return index > boundaryIndex && index <= lastIndex()
                ? Optional.of(entries.get(Math.toIntExact(index - boundaryIndex - 1)))
                : Optional.empty();
    }

    long term(long index) {
        if (index == boundaryIndex) {
            return boundaryTerm;
        }
        return entry(index).map(LogEntry::term).orElse(0L);
    }

    List<LogEntry> range(long fromInclusive, long toInclusive) {
        if (fromInclusive < firstRetainedIndex()
                || toInclusive < fromInclusive - 1
                || toInclusive > lastIndex()) {
            throw new IllegalArgumentException("invalid retained log range");
        }
        return toInclusive < fromInclusive
                ? List.of()
                : entries.subList(
                        Math.toIntExact(fromInclusive - firstRetainedIndex()),
                        Math.toIntExact(toInclusive - boundaryIndex));
    }

    long lastTerm() {
        return entries.isEmpty() ? boundaryTerm : entries.getLast().term();
    }

    LogState append(List<LogEntry> added) {
        return replaceSuffix(lastIndex(), added, commitIndex);
    }

    LogState truncate(long lastIndexKept) {
        return replaceSuffix(lastIndexKept, List.of(), commitIndex);
    }

    LogState commit(long index) {
        if (index < commitIndex) {
            throw new IllegalArgumentException("commit index cannot decrease");
        }
        return new LogState(boundaryIndex, boundaryTerm, entries, index);
    }

    LogState replaceSuffix(long lastIndexKept, List<LogEntry> replacement, long committed) {
        if (lastIndexKept < commitIndex || lastIndexKept > lastIndex()
                || committed < commitIndex) {
            throw new IllegalArgumentException("unsafe suffix replacement");
        }
        ArrayList<LogEntry> updated = new ArrayList<>(
                entries.subList(0, Math.toIntExact(lastIndexKept - boundaryIndex)));
        long next = lastIndexKept + 1;
        for (LogEntry entry : replacement) {
            Objects.requireNonNull(entry, "entry");
            if (entry.index() != next++
                    || entry.payload().length > LogFileCodec.MAX_ENTRY_BYTES) {
                throw new IllegalArgumentException("noncontiguous or oversized LogEntry");
            }
            updated.add(entry);
        }
        return new LogState(boundaryIndex, boundaryTerm, updated, committed);
    }

    LogState compactPrefix(long index, long term) {
        if (index < boundaryIndex || index > commitIndex || term(index) != term) {
            throw new IllegalArgumentException("unsafe compaction boundary");
        }
        if (index == boundaryIndex) {
            return this;
        }
        return new LogState(index, term,
                entries.subList(Math.toIntExact(index - boundaryIndex), entries.size()),
                commitIndex);
    }

    LogState installSnapshot(long index, long term) {
        if (index < boundaryIndex || term < 0 || index == 0) {
            throw new IllegalArgumentException("stale or invalid snapshot boundary");
        }
        if (index == boundaryIndex && term == boundaryTerm) {
            return this;
        }
        if (index <= lastIndex() && term(index) == term) {
            return new LogState(index, term,
                    entries.subList(Math.toIntExact(index - boundaryIndex), entries.size()),
                    Math.max(index, commitIndex));
        }
        if (commitIndex > index) {
            throw new IllegalStateException("snapshot conflicts with committed suffix");
        }
        return new LogState(index, term, List.of(), index);
    }
}

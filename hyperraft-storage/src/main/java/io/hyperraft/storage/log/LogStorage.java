package io.hyperraft.storage.log;

import io.hyperraft.core.log.LogEntry;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Optional;

/**
 * Durable, Group-local opaque Raft log. Mutations are called by the storage
 * executor.
 */
public interface LogStorage {
    /**
     * Reports the append durability contract; unclassified adapters remain unknown.
     */
    default io.hyperraft.core.log.LogDurability durability() {
        return io.hyperraft.core.log.LogDurability.UNKNOWN;
    }

    /**
     * Tries a bounded, immutable locally durable replication view without I/O.
     *
     * <p>A miss must return immediately without entering a mutation monitor or
     * falling back to disk. Callers serialize destructive log changes with use
     * of the returned view. Unknown adapters conservatively return a miss.
     */
    default Optional<ReplicationLogBatch> tryReadReplicationBatch(
            long nextIndex, int maxEntries, int maxBytes) {
        return Optional.empty();
    }

    /**
     * Attempts an inclusive committed range from memory without cold I/O.
     *
     * <p>Return a contiguous, complete immutable range or an empty iterator
     * on a miss. The State worker consumes it in one drain, in order, with
     * snapshot installation serialized. Failures must remain visible at
     * consumption. Adapters without this capability retain single reads.
     */
    default Iterator<LogEntry> tryReadCommittedBatch(long fromInclusive, long toInclusive) {
        return Collections.emptyIterator();
    }

    void append(LogEntry entry);
    void append(List<LogEntry> entries);
    Optional<LogEntry> entry(long index);
    List<LogEntry> entries(long fromInclusive, long toInclusive);
    long lastIndex();
    long lastTerm();
    default long firstRetainedIndex() {
        return 1;
    }
    default long boundaryIndex() {
        return 0;
    }
    default long boundaryTerm() {
        return 0;
    }
    default long term(long index) {
        return entry(index).map(LogEntry::term).orElse(0L);
    }
    long commitIndex();
    void truncateSuffix(long lastIndexKept);
    void commit(long index);
    void replaceSuffix(long lastIndexKept, List<LogEntry> replacement,
                       long newCommitIndex);
    default void compactPrefix(long lastIncludedIndex, long lastIncludedTerm) {
        throw new UnsupportedOperationException("log compaction unavailable");
    }
    default void installSnapshot(long lastIncludedIndex, long lastIncludedTerm) {
        throw new UnsupportedOperationException("snapshot installation unavailable");
    }
}

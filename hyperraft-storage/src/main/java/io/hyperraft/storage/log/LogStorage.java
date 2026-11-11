package io.hyperraft.storage.log;

import io.hyperraft.core.log.LogEntry;
import java.util.List;
import java.util.Optional;

/**
 * Durable, Group-local opaque Raft log. Mutations are called by the storage
 * executor.
 */
public interface LogStorage extends AutoCloseable {
    /**
     * Releases storage resources after callers have stopped and drained all use.
     *
     * <p>The default preserves adapters without retained resources. Implementors
     * must make close idempotent and report failures as unchecked exceptions.
     */
    @Override
    default void close() {
    }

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

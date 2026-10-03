package io.hyperraft.storage.log;

import io.hyperraft.core.log.LogEntry;
import java.util.List;
import java.util.Optional;

/**
 * Durable, Group-local opaque Raft log. Mutations are called by the storage
 * executor.
 */
public interface LogStorage {
    void append(LogEntry entry);
    void append(List<LogEntry> entries);
    Optional<LogEntry> entry(long index);
    List<LogEntry> entries(long fromInclusive, long toInclusive);
    long lastIndex();
    long lastTerm();
    long commitIndex();
    void truncateSuffix(long lastIndexKept);
    void commit(long index);
    void replaceSuffix(long lastIndexKept, List<LogEntry> replacement,
                       long newCommitIndex);
}

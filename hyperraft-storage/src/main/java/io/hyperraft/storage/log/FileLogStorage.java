package io.hyperraft.storage.log;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.storage.file.AtomicStorageFile;
import io.hyperraft.storage.file.ReplicaStorageDirectory;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

/**
 * Publishes a new immutable log image only after the complete replacement is
 * durable.
 */
public final class FileLogStorage implements LogStorage {
    private final AtomicStorageFile file;
    private final LogFileCodec codec = new LogFileCodec();
    private volatile LogState state;

    public FileLogStorage(Path root, NodeId nodeId, GroupId groupId) {
        file = ReplicaStorageDirectory.at(root, nodeId, groupId).file("log.data");
        state =
                file.exists()
                        ? codec.decode(file.read(LogFileCodec.MAX_FILE_BYTES))
                        : new LogState(List.of(), 0);
    }

    @Override
    public synchronized void append(LogEntry entry) {
        append(List.of(entry));
    }

    @Override
    public synchronized void append(List<LogEntry> entries) {
        persist(state.append(entries));
    }

    @Override
    public Optional<LogEntry> entry(long index) {
        return state.entry(index);
    }

    @Override
    public List<LogEntry> entries(long fromInclusive, long toInclusive) {
        return state.range(fromInclusive, toInclusive);
    }

    @Override
    public long lastIndex() {
        return state.lastIndex();
    }

    @Override
    public long lastTerm() {
        return state.lastTerm();
    }

    @Override
    public long firstRetainedIndex() {
        return state.firstRetainedIndex();
    }

    @Override
    public long boundaryIndex() {
        return state.boundaryIndex();
    }

    @Override
    public long boundaryTerm() {
        return state.boundaryTerm();
    }

    @Override
    public long term(long index) {
        return state.term(index);
    }

    @Override
    public long commitIndex() {
        return state.commitIndex();
    }

    @Override
    public synchronized void truncateSuffix(long lastIndexKept) {
        persist(state.truncate(lastIndexKept));
    }

    @Override
    public synchronized void commit(long index) {
        persist(state.commit(index));
    }

    @Override
    public synchronized void replaceSuffix(
            long lastIndexKept, List<LogEntry> replacement, long newCommitIndex) {
        persist(state.replaceSuffix(lastIndexKept, replacement, newCommitIndex));
    }

    @Override
    public synchronized void compactPrefix(long lastIncludedIndex, long lastIncludedTerm) {
        persist(state.compactPrefix(lastIncludedIndex, lastIncludedTerm));
    }

    @Override
    public synchronized void installSnapshot(long lastIncludedIndex, long lastIncludedTerm) {
        persist(state.installSnapshot(lastIncludedIndex, lastIncludedTerm));
    }

    private void persist(LogState after) {
        if (!after.equals(state)) {
            file.replace(codec.encode(after));
            state = after;
        }
    }
}

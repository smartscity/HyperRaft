package io.hyperraft.storage.log;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.storage.config.StorageConfig;
import io.hyperraft.storage.file.AtomicStorageFile;
import io.hyperraft.storage.file.DurableFileIo;
import io.hyperraft.storage.file.ReplicaStorageDirectory;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Group-local durable segmented Raft log behind the stable {@link LogStorage} port.
 *
 * <p>Every mutation is serialized by this owner. Segment bytes are forced before
 * the bounded metadata journal publishes a new last index. Callers run these
 * synchronous methods on the shared storage executor and close after draining
 * all users; the active data and journal descriptors are retained until then.
 */
public final class FileLogStorage implements LogStorage {
    @Override
    public io.hyperraft.core.log.LogDurability durability() {
        return io.hyperraft.core.log.LogDurability.SYNC_CONFIRMED;
    }

    /**
     * Read-only inventory of locally opened durable segments.
     */
    public record SegmentStatistics(int count, long activeBytes) {}
    public static final int DEFAULT_SEGMENT_BYTES = StorageConfig.DEFAULT_SEGMENT_BYTES;

    private final LogMetadataJournal metadataJournal;
    private final SegmentCatalog segments;
    private final LogWriteBuffers ownedWriteBuffers;
    private final RecentLogEntries recent = new RecentLogEntries(256, 1024 * 1024);
    private volatile DurableLogMetadata metadata;
    private volatile Lifetime lifetime = Lifetime.OPEN;
    private volatile long identityGeneration;

    private enum Lifetime {
        OPEN,
        FAILED,
        CLOSED
    }

    /**
     * Captures the segment owner's inventory after a completed operation.
     *
     * <p>The caller may publish this snapshot outside the storage monitor.
     */
    public synchronized SegmentStatistics segmentStatistics() {
        checkHealthy();
        return new SegmentStatistics(segments.segmentCount(), segments.activeSegmentBytes());
    }

    public FileLogStorage(Path root, NodeId nodeId, GroupId groupId) {
        this(root, nodeId, groupId, DEFAULT_SEGMENT_BYTES);
    }

    /**
     * Opens one replica with byte-based segment rotation and no preallocation.
     */
    public FileLogStorage(Path root, NodeId nodeId, GroupId groupId, int segmentBytes) {
        this(root, nodeId, groupId, segmentBytes, LogIoObserver.DISABLED);
    }

    /**
     * Opens one replica with non-authoritative physical I/O observation.
     *
     * <p>The observer is isolated from persistence outcomes before it reaches
     * the segment and metadata owners.
     */
    public FileLogStorage(Path root, NodeId nodeId, GroupId groupId, int segmentBytes,
                          LogIoObserver observer) {
        this(root, nodeId, groupId, segmentBytes, observer, DurableFileIo.SYSTEM);
    }

    /**
     * Opens a replica borrowing the caller's bounded write-buffer pool.
     *
     * <p>Construction failure and Group close release only this log's descriptors;
     * the pool remains owned by its caller after every borrowing log is drained.
     */
    public FileLogStorage(Path root, NodeId nodeId, GroupId groupId, FileLogStorageOptions options) {
        this(root, nodeId, groupId, options, DurableFileIo.SYSTEM, false);
    }

    FileLogStorage(Path root, NodeId nodeId, GroupId groupId, int segmentBytes,
                   LogIoObserver observer, DurableFileIo io) {
        this(root, nodeId, groupId, ownedOptions(segmentBytes, observer), io, true);
    }

    FileLogStorage(Path root, NodeId nodeId, GroupId groupId, FileLogStorageOptions options,
                   DurableFileIo io) {
        this(root, nodeId, groupId, options, io, false);
    }

    private FileLogStorage(Path root, NodeId nodeId, GroupId groupId, FileLogStorageOptions options,
                           DurableFileIo io, boolean ownsBuffers) {
        Objects.requireNonNull(options, "options");
        ownedWriteBuffers = ownsBuffers ? options.writeBuffers() : null;
        LogMetadataJournal opened = null;
        SegmentCatalog openedSegments = null;
        try {
            Objects.requireNonNull(root, "root");
            Objects.requireNonNull(io, "io");
            ReplicaStorageDirectory directory = ReplicaStorageDirectory.at(root, nodeId, groupId);
            LogIoObserver safeObserver = LogIoObserver.safe(options.observer());
            AtomicStorageFile metadataFile = safeObserver == LogIoObserver.DISABLED && io == DurableFileIo.SYSTEM
                    ? directory.file("log.meta")
                    : new AtomicStorageFile(directory.path().resolve("log.meta"),
                            nanos -> safeObserver.forced(LogIoObserver.ForceTarget.METADATA, nanos),
                            safeObserver::wrote,
                            nanos -> safeObserver.forced(LogIoObserver.ForceTarget.DIRECTORY, nanos), io);
            openedSegments = new SegmentCatalog(directory.path().resolve("segments"), options.segmentBytes(),
                    new LogRecordCodec(), safeObserver, io, options.writeBuffers());
            segments = openedSegments;
            byte[] guard = metadataFile.exists()
                    ? metadataFile.read(LogMetadataJournalCodec.GUARD_BYTES) : null;
            if (guard != null && new LogMetadataJournalCodec().isJournalGuard(guard)) {
                opened = LogMetadataJournal.recover(directory.path(), guard, safeObserver, io);
                metadata = opened.metadata();
                segments.recover(metadata);
            } else {
                recoverLegacy(directory.file("log.data"), metadataFile);
                opened = LogMetadataJournal.migrate(directory.path(), metadataFile, metadata, safeObserver, io);
            }
            metadataJournal = opened;
        } catch (RuntimeException | Error failure) {
            releaseAfterFailure(opened, failure);
            releaseAfterFailure(openedSegments, failure);
            releaseAfterFailure(ownedWriteBuffers, failure);
            throw failure;
        }
    }

    private static FileLogStorageOptions ownedOptions(int segmentBytes, LogIoObserver observer) {
        FileLogStorageOptions.validateSegmentBytes(segmentBytes);
        Objects.requireNonNull(observer, "observer");
        return new FileLogStorageOptions(segmentBytes, observer, new LogWriteBuffers(1));
    }

    private void recoverLegacy(AtomicStorageFile legacy, AtomicStorageFile metadataFile) {
        if (metadataFile.exists()) {
            metadata = DurableLogMetadata.load(metadataFile);
            segments.recover(metadata);
        } else if (legacy.exists()) {
            migrate(legacy, metadataFile);
        } else {
            if (segments.hasFiles()) {
                throw LogRecordCodec.corrupt("segment files without durable metadata");
            }
            metadata = DurableLogMetadata.empty();
            metadata.save(metadataFile);
        }
    }

    private void migrate(AtomicStorageFile legacy, AtomicStorageFile metadataFile) {
        LogState old = new LogFileCodec().decode(legacy.read(LogFileCodec.MAX_FILE_BYTES));
        segments.resetForMigration();
        if (!old.entries().isEmpty()) {
            segments.append(old.entries());
        }
        DurableLogMetadata migrated = new DurableLogMetadata(old.boundaryIndex(),
                old.boundaryTerm(), old.lastIndex(), old.commitIndex());
        migrated.save(metadataFile);
        metadata = migrated;
    }

    @Override
    public synchronized void append(LogEntry entry) {
        append(List.of(entry));
    }

    @Override
    public synchronized void append(List<LogEntry> entries) {
        checkHealthy();
        validateReplacement(metadata.lastIndex(), entries);
        if (entries.isEmpty()) {
            return;
        }
        try {
            segments.append(entries);
            publish(new DurableLogMetadata(metadata.boundaryIndex(), metadata.boundaryTerm(),
                    entries.getLast().index(), metadata.commitIndex()));
            entries.forEach(recent::retain);
        } catch (RuntimeException failure) {
            lifetime = Lifetime.FAILED;
            throw failure;
        }
    }

    /**
     * Captures durable cached entries and prefix without touching segment state.
     *
     * <p>Metadata identity and an even destructive-mutation generation validate
     * the whole view. Appends may proceed concurrently; unpublished entries are
     * excluded. A miss never falls back to the serialized reader.
     */
    @Override
    public Optional<ReplicationLogBatch> tryReadReplicationBatch(
            long nextIndex, int maxEntries, int maxBytes) {
        if (maxEntries < 1 || maxBytes < 1) {
            throw new IllegalArgumentException("invalid replication bounds");
        }
        checkHealthy();
        long generation = identityGeneration;
        DurableLogMetadata observed = metadata;
        if ((generation & 1) != 0 || nextIndex <= observed.boundaryIndex()
                || nextIndex > observed.lastIndex()) {
            return Optional.empty();
        }
        long previous = nextIndex - 1;
        LogEntry prefix = previous == observed.boundaryIndex() ? null : recent.entry(previous);
        if (previous != observed.boundaryIndex() && prefix == null) {
            return Optional.empty();
        }
        long through = nextIndex + Math.min(observed.lastIndex() - nextIndex, maxEntries - 1L);
        List<LogEntry> cached = recent.entries(nextIndex, through);
        if (cached == null) {
            return Optional.empty();
        }
        int count = 0;
        long bytes = 0;
        for (LogEntry entry : cached) {
            long size = entry.payloadLength() + 21L;
            if (count > 0 && bytes + size > maxBytes) {
                break;
            }
            count++;
            bytes += size;
        }
        if (metadata != observed || identityGeneration != generation) {
            return Optional.empty();
        }
        checkHealthy();
        return Optional.of(new ReplicationLogBatch(previous,
                prefix == null ? observed.boundaryTerm() : prefix.term(), cached.subList(0, count)));
    }

    /**
     * Reuses an immutable committed identity without waiting for unrelated WAL or
     * metadata I/O. A miss or concurrent metadata transition takes the original
     * serialized storage path; no uncommitted identity bypasses that monitor.
     */
    @Override
    public Optional<LogEntry> entry(long index) {
        checkHealthy();
        DurableLogMetadata observed = metadata;
        if (index > observed.boundaryIndex() && index <= observed.commitIndex()) {
            LogEntry cached = recent.entry(index);
            if (cached != null && metadata == observed) {
                checkHealthy();
                return Optional.of(cached);
            }
        }
        return retainedEntry(index);
    }

    private synchronized Optional<LogEntry> retainedEntry(long index) {
        checkHealthy();
        if (index <= metadata.boundaryIndex() || index > metadata.lastIndex()) {
            return Optional.empty();
        }
        LogEntry cached = recent.entry(index);
        if (cached != null) {
            return Optional.of(cached);
        }
        LogEntry loaded = segments.entry(index);
        recent.retain(loaded);
        return Optional.of(loaded);
    }

    /**
     * Reuses an all-hit committed range under one short cache monitor. Partial
     * hits and uncommitted ranges remain serialized with durable mutations.
     */
    @Override
    public List<LogEntry> entries(long fromInclusive, long toInclusive) {
        checkHealthy();
        DurableLogMetadata observed = metadata;
        if (fromInclusive > observed.boundaryIndex() && toInclusive >= fromInclusive
                && toInclusive <= observed.commitIndex()) {
            List<LogEntry> cached = recent.entries(fromInclusive, toInclusive);
            if (cached != null && metadata == observed) {
                checkHealthy();
                return cached;
            }
        }
        return retainedEntries(fromInclusive, toInclusive);
    }

    private synchronized List<LogEntry> retainedEntries(long fromInclusive, long toInclusive) {
        checkHealthy();
        if (fromInclusive < firstRetainedIndex() || toInclusive < fromInclusive - 1
                || toInclusive > metadata.lastIndex()) {
            throw new IllegalArgumentException("invalid retained log range");
        }
        if (toInclusive < fromInclusive) {
            return List.of();
        }
        List<LogEntry> cached = recent.entries(fromInclusive, toInclusive);
        if (cached != null) {
            return cached;
        }
        List<LogEntry> loaded = segments.entries(fromInclusive, toInclusive);
        loaded.forEach(recent::retain);
        return loaded;
    }

    @Override
    public long lastIndex() {
        return metadata.lastIndex();
    }

    @Override
    public long lastTerm() {
        return term(metadata.lastIndex());
    }

    @Override
    public long firstRetainedIndex() {
        return metadata.boundaryIndex() + 1;
    }

    @Override
    public long boundaryIndex() {
        return metadata.boundaryIndex();
    }

    @Override
    public long boundaryTerm() {
        return metadata.boundaryTerm();
    }

    @Override
    public long term(long index) {
        checkHealthy();
        DurableLogMetadata observed = metadata;
        if (index == observed.boundaryIndex()) {
            return observed.boundaryTerm();
        }
        if (index <= observed.boundaryIndex() || index > observed.lastIndex()) {
            return 0;
        }
        try {
            return segments.term(index);
        } catch (RuntimeException missing) {
            DurableLogMetadata latest = metadata;
            if (latest != observed && (index <= latest.boundaryIndex()
                    || index > latest.lastIndex())) {
                return index == latest.boundaryIndex() ? latest.boundaryTerm() : 0;
            }
            throw missing;
        }
    }

    @Override
    public long commitIndex() {
        return metadata.commitIndex();
    }

    @Override
    public synchronized void truncateSuffix(long lastIndexKept) {
        checkHealthy();
        if (lastIndexKept < metadata.commitIndex() || lastIndexKept > metadata.lastIndex()) {
            throw new IllegalArgumentException("unsafe suffix truncation");
        }
        if (lastIndexKept == metadata.lastIndex()) {
            return;
        }
        identityGeneration++;
        try {
            publish(new DurableLogMetadata(metadata.boundaryIndex(), metadata.boundaryTerm(),
                    lastIndexKept, metadata.commitIndex()));
            segments.truncateSuffix(lastIndexKept);
            recent.truncateAfter(lastIndexKept);
        } catch (RuntimeException failure) {
            lifetime = Lifetime.FAILED;
            throw failure;
        } finally {
            identityGeneration++;
        }
    }

    @Override
    public synchronized void commit(long index) {
        checkHealthy();
        if (index < metadata.commitIndex() || index > metadata.lastIndex()) {
            throw new IllegalArgumentException("invalid commit index");
        }
        if (index != metadata.commitIndex()) {
            try {
                publish(new DurableLogMetadata(metadata.boundaryIndex(), metadata.boundaryTerm(),
                        metadata.lastIndex(), index));
            } catch (RuntimeException failure) {
                lifetime = Lifetime.FAILED;
                throw failure;
            }
        }
    }

    @Override
    public synchronized void replaceSuffix(long lastIndexKept, List<LogEntry> replacement,
                                           long newCommitIndex) {
        checkHealthy();
        if (lastIndexKept < metadata.commitIndex() || lastIndexKept > metadata.lastIndex()
                || newCommitIndex < metadata.commitIndex()
                || newCommitIndex > lastIndexKept + replacement.size()) {
            throw new IllegalArgumentException("unsafe suffix replacement");
        }
        validateReplacement(lastIndexKept, replacement);
        truncateSuffix(lastIndexKept);
        if (replacement.isEmpty()) {
            commit(newCommitIndex);
            return;
        }
        try {
            segments.append(replacement);
            publish(new DurableLogMetadata(metadata.boundaryIndex(), metadata.boundaryTerm(),
                    replacement.getLast().index(), newCommitIndex));
            replacement.forEach(recent::retain);
        } catch (RuntimeException failure) {
            lifetime = Lifetime.FAILED;
            throw failure;
        }
    }

    @Override
    public synchronized void compactPrefix(long lastIncludedIndex, long lastIncludedTerm) {
        checkHealthy();
        if (lastIncludedIndex < metadata.boundaryIndex()
                || lastIncludedIndex > metadata.commitIndex()
                || term(lastIncludedIndex) != lastIncludedTerm) {
            throw new IllegalArgumentException("unsafe compaction boundary");
        }
        if (lastIncludedIndex == metadata.boundaryIndex()) {
            return;
        }
        identityGeneration++;
        try {
            publish(new DurableLogMetadata(lastIncludedIndex, lastIncludedTerm,
                    metadata.lastIndex(), metadata.commitIndex()));
            segments.compactPrefix(lastIncludedIndex);
            recent.compactThrough(lastIncludedIndex);
        } catch (RuntimeException failure) {
            lifetime = Lifetime.FAILED;
            throw failure;
        } finally {
            identityGeneration++;
        }
    }

    @Override
    public synchronized void installSnapshot(long lastIncludedIndex, long lastIncludedTerm) {
        checkHealthy();
        if (lastIncludedIndex < metadata.boundaryIndex() || lastIncludedIndex == 0
                || lastIncludedTerm < 0) {
            throw new IllegalArgumentException("stale or invalid snapshot boundary");
        }
        if (lastIncludedIndex == metadata.boundaryIndex()
                && lastIncludedTerm == metadata.boundaryTerm()) {
            return;
        }
        boolean matches = lastIncludedIndex <= metadata.lastIndex()
                && term(lastIncludedIndex) == lastIncludedTerm;
        if (!matches && metadata.commitIndex() >= lastIncludedIndex) {
            throw new IllegalStateException("snapshot conflicts with committed suffix");
        }
        identityGeneration++;
        try {
            recent.clear();
            if (matches) {
                publish(new DurableLogMetadata(lastIncludedIndex, lastIncludedTerm,
                        metadata.lastIndex(), Math.max(lastIncludedIndex, metadata.commitIndex())));
            } else {
                publish(new DurableLogMetadata(lastIncludedIndex, lastIncludedTerm,
                        lastIncludedIndex, lastIncludedIndex));
                segments.truncateSuffix(lastIncludedIndex);
            }
            segments.compactPrefix(lastIncludedIndex);
        } catch (RuntimeException failure) {
            lifetime = Lifetime.FAILED;
            throw failure;
        } finally {
            identityGeneration++;
        }
    }

    private void publish(DurableLogMetadata after) {
        metadataJournal.publish(after);
        metadata = after;
    }

    private void validateReplacement(long lastIndexKept, List<LogEntry> replacement) {
        Objects.requireNonNull(replacement, "replacement");
        long expected = lastIndexKept + 1;
        long previousTerm = term(lastIndexKept);
        for (LogEntry entry : replacement) {
            Objects.requireNonNull(entry, "entry");
            if (entry.index() != expected++ || entry.term() < previousTerm
                    || entry.payloadLength() > LogRecordCodec.MAX_ENTRY_BYTES) {
                throw new IllegalArgumentException("noncontiguous, decreasing, or oversized log entry");
            }
            previousTerm = entry.term();
        }
    }

    private void checkHealthy() {
        if (lifetime == Lifetime.FAILED) {
            throw new IllegalStateException("log storage requires recovery after failed mutation");
        }
        checkOpen();
    }

    private void checkOpen() {
        if (lifetime == Lifetime.CLOSED) {
            throw new IllegalStateException("log storage is closed");
        }
    }

    /**
     * Releases both retained descriptors after all callers have been drained.
     *
     * <p>Immutable published metadata remains readable for stopped Replica/Apply
     * diagnostics. Payload access and mutations remain rejected after close.
     *
     * <p>No new durable state is published. Both releases are attempted, failures
     * are propagated with suppression, and repeated close calls are harmless.
     */
    @Override
    public synchronized void close() {
        if (lifetime == Lifetime.CLOSED) {
            return;
        }
        lifetime = Lifetime.CLOSED;
        RuntimeException failure = null;
        try {
            segments.close();
        } catch (RuntimeException closed) {
            failure = closed;
        }
        try {
            metadataJournal.close();
        } catch (RuntimeException closed) {
            if (failure == null) {
                failure = closed;
            } else {
                failure.addSuppressed(closed);
            }
        }
        recent.clear();
        if (ownedWriteBuffers != null) {
            try {
                ownedWriteBuffers.close();
            } catch (RuntimeException closeFailure) {
                if (failure == null) {
                    failure = closeFailure;
                } else {
                    failure.addSuppressed(closeFailure);
                }
            }
        }
        if (failure != null) {
            throw failure;
        }
    }

    private static void releaseAfterFailure(AutoCloseable resource, Throwable failure) {
        if (resource == null) {
            return;
        }
        try {
            resource.close();
        } catch (Exception closed) {
            failure.addSuppressed(closed);
        }
    }
}

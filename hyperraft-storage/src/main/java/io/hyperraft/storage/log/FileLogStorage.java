package io.hyperraft.storage.log;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.storage.config.StorageConfig;
import io.hyperraft.storage.file.DurableFileIo;
import io.hyperraft.storage.file.ReplicaStorageDirectory;

import java.nio.file.Path;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * Group-local durable segmented Raft log behind the stable {@link LogStorage} port.
 *
 * <p>This owner serializes mutations and publishes logical bounds only after
 * the selected layout confirms durability. Callers run these synchronous
 * methods on the shared storage executor.
 */
public final class FileLogStorage implements PrefixCommitStorage {
    @Override
    public io.hyperraft.core.log.LogDurability durability() {
        return io.hyperraft.core.log.LogDurability.SYNC_CONFIRMED;
    }

    /**
     * Read-only inventory of locally opened durable segments.
     */
    public record SegmentStatistics(int count, long activeBytes) {}
    public static final int DEFAULT_SEGMENT_BYTES = StorageConfig.DEFAULT_SEGMENT_BYTES;
    private static final int MIN_SEGMENT_BYTES = 64 * 1024;
    private static final int MAX_SEGMENT_BYTES = 1024 * 1024 * 1024;

    private final LogLayout layout;
    private final RecentLogEntries recent = new RecentLogEntries(256, 1024 * 1024);
    private volatile DurableLogMetadata metadata;
    private volatile Throwable mutationFailure;
    private volatile long identityGeneration;

    /**
     * Captures the segment owner's inventory after a completed operation.
     *
     * <p>The caller may publish this snapshot outside the storage monitor.
     */
    public synchronized SegmentStatistics segmentStatistics() {
        return new SegmentStatistics(layout.segments.segmentCount(), layout.segments.activeSegmentBytes());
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

    FileLogStorage(Path root, NodeId nodeId, GroupId groupId, int segmentBytes,
                   LogIoObserver observer, DurableFileIo io) {
        Objects.requireNonNull(root, "root");
        if (segmentBytes < MIN_SEGMENT_BYTES || segmentBytes > MAX_SEGMENT_BYTES) {
            throw new IllegalArgumentException("segment size outside supported bounds");
        }
        var opened = LogOpening.open(ReplicaStorageDirectory.at(root, nodeId, groupId), segmentBytes,
                LogIoObserver.safe(observer), io);
        layout = opened.layout();
        metadata = opened.bounds();
    }

    @Override
    public synchronized void append(LogEntry entry) {
        append(List.of(entry));
    }

    @Override
    public synchronized void append(List<LogEntry> entries) {
        checkHealthy();
        entries = List.copyOf(entries);
        if (entries.isEmpty()) {
            return;
        }
        var before = metadata;
        validateReplacement(before.lastIndex(), entries);
        appendKnown(entries, before.commitIndex());
    }

    @Override
    public synchronized void appendWithCommit(List<LogEntry> entries, LongSupplier eligibleCommit) {
        var batch = List.copyOf(entries);
        var before = validateSampledAppend(batch, eligibleCommit);
        publishAppend(batch, () -> layout.appendAfterForce(batch, before, eligibleCommit));
    }

    @Override
    public synchronized void appendAtPublication(List<LogEntry> entries, LongSupplier eligibleCommit) {
        var batch = List.copyOf(entries);
        var before = validateSampledAppend(batch, eligibleCommit);
        publishAppend(batch, () -> layout.appendAtPublication(batch, before, eligibleCommit));
    }

    private DurableLogMetadata validateSampledAppend(List<LogEntry> entries, LongSupplier eligible) {
        checkHealthy();
        if (entries.isEmpty()) {
            throw new IllegalArgumentException("prefix commit requires a nonempty append");
        }
        Objects.requireNonNull(eligible, "eligibleCommit");
        validateReplacement(metadata.lastIndex(), entries);
        return metadata;
    }

    /**
     * Persists already validated local appends and follower replacements.
     */
    private void appendKnown(List<LogEntry> entries, long commit) {
        var after = new DurableLogMetadata(metadata.boundaryIndex(), metadata.boundaryTerm(),
                entries.getLast().index(), commit);
        publishAppend(entries, () -> {
            layout.append(entries, after);
            return after;
        });
    }

    private void publishAppend(List<LogEntry> entries, Supplier<DurableLogMetadata> write) {
        try {
            metadata = write.get();
            entries.forEach(recent::retain);
        } catch (RuntimeException | Error failure) {
            mutationFailure = failure;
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
     * Captures only a complete cache hit below the observed durable commit.
     * The cache bounds the retained identities and never calls the consumer.
     */
    @Override
    public Iterator<LogEntry> tryReadCommittedBatch(long fromInclusive, long toInclusive) {
        checkHealthy();
        DurableLogMetadata observed = metadata;
        if (fromInclusive <= observed.boundaryIndex() || toInclusive < fromInclusive
                || toInclusive > observed.commitIndex()) {
            return Collections.emptyIterator();
        }
        var batch = recent.entries(fromInclusive, toInclusive);
        if (batch == null || metadata != observed) {
            return Collections.emptyIterator();
        }
        checkHealthy();
        return new CommittedRange(batch.iterator());
    }

    /**
     * Keeps the same poisoned-owner and snapshot barriers as a single read.
     * A newer monotone append cannot change a committed identity.
     */
    @lombok.RequiredArgsConstructor
    private final class CommittedRange implements Iterator<LogEntry> {
        private final Iterator<LogEntry> entries;

        @Override
        public boolean hasNext() {
            return entries.hasNext();
        }

        @Override
        public LogEntry next() {
            checkHealthy();
            LogEntry entry = entries.next();
            if (entry.index() <= metadata.boundaryIndex()) {
                throw new IllegalStateException("committed entry compacted during apply");
            }
            return entry;
        }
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
        LogEntry loaded = layout.entry(index);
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
        List<LogEntry> loaded = layout.entries(fromInclusive, toInclusive);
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
            return layout.term(index);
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
            publishFence(new DurableLogMetadata(metadata.boundaryIndex(), metadata.boundaryTerm(),
                    lastIndexKept, metadata.commitIndex()));
            layout.segments.truncateSuffix(lastIndexKept);
            recent.truncateAfter(lastIndexKept);
        } catch (RuntimeException | Error failure) {
            mutationFailure = failure;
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
                var after = new DurableLogMetadata(metadata.boundaryIndex(), metadata.boundaryTerm(),
                        metadata.lastIndex(), index);
                layout.commit(after);
                metadata = after;
            } catch (RuntimeException | Error failure) {
                mutationFailure = failure;
                throw failure;
            }
        }
    }

    @Override
    public synchronized void replaceSuffix(long lastIndexKept, List<LogEntry> replacement,
                                           long newCommitIndex) {
        checkHealthy();
        replacement = List.copyOf(replacement);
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
        appendKnown(replacement, newCommitIndex);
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
            publishFence(new DurableLogMetadata(lastIncludedIndex, lastIncludedTerm,
                    metadata.lastIndex(), metadata.commitIndex()));
            layout.segments.compactPrefix(lastIncludedIndex);
            recent.compactThrough(lastIncludedIndex);
        } catch (RuntimeException | Error failure) {
            mutationFailure = failure;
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
                publishFence(new DurableLogMetadata(lastIncludedIndex, lastIncludedTerm,
                        metadata.lastIndex(), Math.max(lastIncludedIndex, metadata.commitIndex())));
            } else {
                publishFence(new DurableLogMetadata(lastIncludedIndex, lastIncludedTerm,
                        lastIncludedIndex, lastIncludedIndex));
                layout.segments.truncateSuffix(lastIncludedIndex);
            }
            layout.segments.compactPrefix(lastIncludedIndex);
        } catch (RuntimeException | Error failure) {
            mutationFailure = failure;
            throw failure;
        } finally {
            identityGeneration++;
        }
    }

    private void publishFence(DurableLogMetadata after) {
        layout.checkpoint();
        layout.fence(after);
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
        // An owner may read a term after the worker failed but before its
        // future completed. Retain the original cause across that race.
        Throwable failure = mutationFailure;
        if (failure != null) {
            throw new IllegalStateException("log storage requires recovery after failed mutation: " + failure,
                    failure);
        }
    }
}

package io.hyperraft.server;

import io.hyperraft.core.log.LogEntry;
import io.hyperraft.observability.catalog.MetricId;
import io.hyperraft.observability.metric.CounterHandle;
import io.hyperraft.observability.metric.HistogramHandle;
import io.hyperraft.observability.metric.ObservationRegistry;
import io.hyperraft.observability.metric.StorageSegmentObservation;
import io.hyperraft.storage.log.FileLogStorage;
import io.hyperraft.storage.log.PrefixCommitStorage;

import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.LongSupplier;

/**
 * Observes completed durable log operations at the storage port boundary.
 *
 * <p>Each handle is bound once. An append is counted only after the delegate
 * completes; elapsed time uses a monotonic clock. The decorator delegates all
 * safety checks and persistence ordering unchanged.
 */
final class ObservedLogStorage implements PrefixCommitStorage {
    @Override
    public io.hyperraft.core.log.LogDurability durability() {
        return delegate.durability();
    }

    private final FileLogStorage delegate;
    private final StorageSegmentObservation.Slot segments;
    private final CounterHandle appendedEntries;
    private final CounterHandle appendedBytes;
    private final CounterHandle suffixTruncations;
    private final CounterHandle prefixTruncations;
    private final HistogramHandle appendBatch;
    private final HistogramHandle writeDuration;

    ObservedLogStorage(FileLogStorage delegate, ObservationRegistry registry,
                       StorageSegmentObservation.Slot segments) {
        this.delegate = Objects.requireNonNull(delegate, "delegate");
        this.segments = Objects.requireNonNull(segments, "segments");
        Objects.requireNonNull(registry, "registry");
        appendedEntries = registry.counter(MetricId.STORAGE_APPEND_ENTRIES, Map.of());
        appendedBytes = registry.counter(MetricId.STORAGE_APPEND_BYTES, Map.of());
        suffixTruncations = registry.counter(MetricId.STORAGE_TRUNCATE,
                Map.of("direction", "SUFFIX"));
        prefixTruncations = registry.counter(MetricId.STORAGE_TRUNCATE,
                Map.of("direction", "PREFIX"));
        appendBatch = registry.histogram(MetricId.STORAGE_APPEND_BATCH_SIZE, Map.of());
        writeDuration = registry.histogram(MetricId.STORAGE_WRITE_DURATION, Map.of());
        refreshSegments();
    }

    @Override
    public void append(LogEntry entry) {
        append(List.of(entry));
    }

    @Override
    public void append(List<LogEntry> entries) {
        long started = System.nanoTime();
        delegate.append(entries);
        recordAppend(entries, started);
    }

    @Override
    public void appendWithCommit(List<LogEntry> entries, LongSupplier eligibleCommit) {
        long started = System.nanoTime();
        delegate.appendWithCommit(entries, eligibleCommit);
        recordAppend(entries, started);
    }

    @Override
    public void appendAtPublication(List<LogEntry> entries, LongSupplier eligibleCommit) {
        long started = System.nanoTime();
        delegate.appendAtPublication(entries, eligibleCommit);
        recordAppend(entries, started);
    }

    /**
     * Accounts for the batch only after all of its durable bounds are published.
     */
    private void recordAppend(List<LogEntry> entries, long started) {
        refreshSegments();
        if (!entries.isEmpty()) {
            long bytes = 0;
            for (LogEntry entry : entries) {
                bytes += entry.payloadLength();
            }
            appendedEntries.add(entries.size());
            appendedBytes.add(bytes);
            appendBatch.record(entries.size());
            writeDuration.record((System.nanoTime() - started) / 1_000_000_000.0);
        }
    }

    @Override
    public Optional<io.hyperraft.storage.log.ReplicationLogBatch> tryReadReplicationBatch(
            long nextIndex, int maxEntries, int maxBytes) {
        return delegate.tryReadReplicationBatch(nextIndex, maxEntries, maxBytes);
    }

    @Override
    public Iterator<LogEntry> tryReadCommittedBatch(long fromInclusive, long toInclusive) {
        return delegate.tryReadCommittedBatch(fromInclusive, toInclusive);
    }

    @Override
    public Optional<LogEntry> entry(long index) {
        return delegate.entry(index);
    }

    @Override
    public List<LogEntry> entries(long fromInclusive, long toInclusive) {
        return delegate.entries(fromInclusive, toInclusive);
    }

    @Override
    public long lastIndex() {
        return delegate.lastIndex();
    }

    @Override
    public long lastTerm() {
        return delegate.lastTerm();
    }

    @Override
    public long firstRetainedIndex() {
        return delegate.firstRetainedIndex();
    }

    @Override
    public long boundaryIndex() {
        return delegate.boundaryIndex();
    }

    @Override
    public long boundaryTerm() {
        return delegate.boundaryTerm();
    }

    @Override
    public long term(long index) {
        return delegate.term(index);
    }

    @Override
    public long commitIndex() {
        return delegate.commitIndex();
    }

    @Override
    public void truncateSuffix(long lastIndexKept) {
        long previous = delegate.lastIndex();
        delegate.truncateSuffix(lastIndexKept);
        refreshSegments();
        if (lastIndexKept < previous) {
            suffixTruncations.increment();
        }
    }

    @Override
    public void commit(long index) {
        delegate.commit(index);
    }

    @Override
    public void replaceSuffix(long lastIndexKept, List<LogEntry> replacement,
                              long newCommitIndex) {
        long previous = delegate.lastIndex();
        long started = System.nanoTime();
        delegate.replaceSuffix(lastIndexKept, replacement, newCommitIndex);
        refreshSegments();
        if (lastIndexKept < previous) {
            suffixTruncations.increment();
        }
        if (!replacement.isEmpty()) {
            long bytes = 0;
            for (LogEntry entry : replacement) {
                bytes += entry.payloadLength();
            }
            appendedEntries.add(replacement.size());
            appendedBytes.add(bytes);
            appendBatch.record(replacement.size());
            writeDuration.record((System.nanoTime() - started) / 1_000_000_000.0);
        }
    }

    @Override
    public void compactPrefix(long lastIncludedIndex, long lastIncludedTerm) {
        long previous = delegate.boundaryIndex();
        delegate.compactPrefix(lastIncludedIndex, lastIncludedTerm);
        refreshSegments();
        if (lastIncludedIndex > previous) {
            prefixTruncations.increment();
        }
    }

    @Override
    public void installSnapshot(long lastIncludedIndex, long lastIncludedTerm) {
        delegate.installSnapshot(lastIncludedIndex, lastIncludedTerm);
        refreshSegments();
    }

    private void refreshSegments() {
        FileLogStorage.SegmentStatistics current = delegate.segmentStatistics();
        segments.publish(current.count(), current.activeBytes());
    }
}

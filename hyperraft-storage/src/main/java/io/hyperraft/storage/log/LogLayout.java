package io.hyperraft.storage.log;

import io.hyperraft.core.log.LogEntry;
import io.hyperraft.storage.file.AtomicStorageFile;
import java.util.List;
import java.util.function.LongSupplier;

/**
 * Owns the physical ordering of one replica's log. The FileLogStorage mutation
 * monitor serializes all calls except indexed term lookup. Returned bounds
 * are durable and may be published to the protocol owner.
 */
abstract sealed class LogLayout permits LogLayout.Segmented, JournalLayout {
    final SegmentCatalog segments;

    LogLayout(SegmentCatalog segments) {
        this.segments = segments;
    }

    /**
     * Appends with a known commit bound, including a follower's validated decision.
     */
    abstract void append(List<LogEntry> entries, DurableLogMetadata after);

    /**
     * Publishes a commit advance without waiting for a future append.
     */
    abstract void commit(DurableLogMetadata after);

    /**
     * Replaces the authoritative bounds before any destructive physical cleanup.
     */
    abstract void fence(DurableLogMetadata after);

    /**
     * Materializes a journal suffix before a structural change or an operation
     * that requires the strict after-force sampling contract.
     */
    void checkpoint() {
        // A segmented log already stores the entire published suffix in segments.
    }

    /**
     * Always samples after the new segment records are durable. This also
     * preserves the original optional storage port for journal-backed callers.
     */
    final DurableLogMetadata appendAfterForce(List<LogEntry> entries, DurableLogMetadata before,
                                               LongSupplier eligible) {
        checkpoint();
        segments.append(entries);
        var after = qualifiedBounds(entries, before, eligible);
        fence(after);
        return after;
    }

    /**
     * Adapters may move the sample earlier when records and bounds share a force.
     */
    DurableLogMetadata appendAtPublication(List<LogEntry> entries, DurableLogMetadata before,
                                            LongSupplier eligible) {
        return appendAfterForce(entries, before, eligible);
    }

    static DurableLogMetadata qualifiedBounds(List<LogEntry> entries, DurableLogMetadata before,
                                               LongSupplier eligible) {
        long commit = eligible.getAsLong();
        if (commit < before.commitIndex() || commit > before.lastIndex()) {
            throw new IllegalArgumentException("commit outside the prior durable prefix");
        }
        return new DurableLogMetadata(before.boundaryIndex(), before.boundaryTerm(),
                entries.getLast().index(), commit);
    }

    long term(long index) {
        return segments.term(index);
    }

    LogEntry entry(long index) {
        return segments.entry(index);
    }

    List<LogEntry> entries(long first, long last) {
        return segments.entries(first, last);
    }

    /**
     * Original format. The metadata file is the sole authority for bounds.
     */
    static final class Segmented extends LogLayout {
        private final AtomicStorageFile metadata;

        Segmented(SegmentCatalog segments, AtomicStorageFile metadata) {
            super(segments);
            this.metadata = metadata;
        }

        @Override
        void append(List<LogEntry> entries, DurableLogMetadata after) {
            segments.append(entries);
            fence(after);
        }

        @Override
        void commit(DurableLogMetadata after) {
            fence(after);
        }

        @Override
        void fence(DurableLogMetadata after) {
            after.save(metadata);
        }
    }
}

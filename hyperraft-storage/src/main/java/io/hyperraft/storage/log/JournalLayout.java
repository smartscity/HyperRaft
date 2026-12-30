package io.hyperraft.storage.log;

import io.hyperraft.core.log.LogEntry;
import java.util.ArrayList;
import java.util.List;
import java.util.function.LongSupplier;

/**
 * Combines records and durable bounds in a bounded active file. Older entries
 * stay in the existing segment catalog. No extra worker or open channel is kept.
 *
 * <p>Publication precedes protocol visibility. At checkpoint, force the segment
 * copy before replacing the old journal. A crash before replacement leaves the
 * old base and frames authoritative. Recovery discards any extra segment bytes.
 */
final class JournalLayout extends LogLayout {
    private final PublicationJournal journal;
    private volatile JournalTail tail;
    private CheckpointImage image;

    JournalLayout(SegmentCatalog segments, PublicationJournal journal) {
        super(segments);
        this.journal = journal;
        var base = journal.base();
        segments.recover(base);
        var recovered = journal.recovered();
        long previousTerm = base.lastIndex() == base.boundaryIndex()
                ? base.boundaryTerm() : segments.term(base.lastIndex());
        if (!recovered.isEmpty() && recovered.getFirst().term() < previousTerm) {
            throw LogRecordCodec.corrupt("term regression across journal checkpoint");
        }
        tail = new JournalTail(base.lastIndex());
        tail.add(recovered);
        // A nonempty recovered suffix has no matching encoded pages.
        image = recovered.isEmpty() ? new CheckpointImage(base.lastIndex()) : null;
        if (journal.latest().lastIndex() - base.lastIndex() != recovered.size()) {
            throw LogRecordCodec.corrupt("missing journal suffix");
        }
    }

    @Override
    DurableLogMetadata appendAtPublication(List<LogEntry> entries, DurableLogMetadata before,
                                           LongSupplier eligible) {
        if (!journal.fits(entries)) {
            materialize(entries);
            // The owner can offer newer evidence during the segment force.
            // Never qualify a record in this incoming batch.
            var after = qualifiedBounds(entries, before, eligible);
            fence(after);
            return after;
        }
        segments.reserveFirst(image, journal.base().lastIndex() + 1);
        var after = journal.appendQualified(entries, before, eligible, image);
        tail.add(entries);
        return after;
    }

    @Override
    void append(List<LogEntry> entries, DurableLogMetadata after) {
        if (journal.fits(entries)) {
            publish(entries, after);
        } else {
            materialize(entries);
            fence(after);
        }
    }

    private void publish(List<LogEntry> entries, DurableLogMetadata after) {
        segments.reserveFirst(image, journal.base().lastIndex() + 1);
        journal.append(entries, after, image);
        tail.add(entries);
    }

    /**
     * Keep the old generation authoritative until all incoming bytes and
     * the old suffix are forced. Recovery trims any unpublished extension.
     */
    private void materialize(List<LogEntry> incoming) {
        segments.rollover(tail.records(), image, incoming);
    }

    @Override
    void commit(DurableLogMetadata after) {
        if (journal.fits(List.of())) {
            journal.append(List.of(), after);
        } else {
            materialize(List.of());
            fence(after);
        }
    }

    @Override
    void checkpoint() {
        if (!journal.latest().equals(journal.base())) {
            segments.checkpoint(tail.records(), image);
            fence(journal.latest());
        }
    }

    @Override
    void fence(DurableLogMetadata after) {
        journal.reset(after);
        tail = new JournalTail(after.lastIndex());
        image = new CheckpointImage(after.lastIndex());
    }

    @Override
    long term(long index) {
        var current = tail;
        // During truncation the new empty tail can precede the new bounds.
        // The old prefix stays in segments until those bounds are visible.
        return current.contains(index) ? current.get(index).term() : segments.term(index);
    }

    @Override
    LogEntry entry(long index) {
        return index > tail.base() ? tail.get(index) : segments.entry(index);
    }

    @Override
    List<LogEntry> entries(long first, long last) {
        long base = tail.base();
        if (last <= base) {
            return segments.entries(first, last);
        }
        var result = new ArrayList<LogEntry>();
        if (first <= base) {
            result.addAll(segments.entries(first, base));
        }
        int from = Math.toIntExact(Math.max(first - base - 1, 0));
        int to = Math.toIntExact(last - base);
        result.addAll(tail.records().subList(from, to));
        return List.copyOf(result);
    }
}

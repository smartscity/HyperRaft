package io.hyperraft.runtime.replica;

import io.hyperraft.core.log.LogEntry;
import io.hyperraft.observability.WriteTimeline.Stage;
import java.util.ArrayList;
import java.util.List;

/**
 * One ordered storage operation with one to three distinct logical batches.
 *
 * <p>The dispatcher owns the bindings and receipts. Only the worker releases
 * retained bytes once it has accepted the operation. Each peer request keeps
 * its original logical range even if the journal shares one descriptor.
 */
record LeaderPublication(LeaderAppendBatch first, LeaderAppendBatch second,
                         LeaderAppendBatch third, List<LogEntry> entries) {

    static LeaderPublication single(LeaderAppendBatch first) {
        return new LeaderPublication(first, null, null, first.entries());
    }

    static LeaderPublication pair(LeaderAppendBatch first, LeaderAppendBatch second) {
        var records = new ArrayList<>(first.entries());
        records.addAll(second.entries());
        return new LeaderPublication(first, second, null, List.copyOf(records));
    }

    /**
     * The leader may extend a complete pair once before submitting it.
     * Retain independent receipts and release actions for all three ranges.
     */
    LeaderPublication extend(LeaderAppendBatch suffix) {
        if (!fullPair() || suffix.entries().size() != HotRefill.ENTRIES
                || !PublicationBatchPolicy.accepts(suffix.entries(),
                        entries.getLast().term(), entries.getLast().index())) {
            throw new IllegalStateException("publication suffix does not extend the pair");
        }
        var records = new ArrayList<LogEntry>(entries.size() + suffix.entries().size());
        records.addAll(entries);
        records.addAll(suffix.entries());
        return new LeaderPublication(first, second, suffix, List.copyOf(records));
    }

    boolean fullPair() {
        return second != null && third == null && first.entries().size() == HotRefill.ENTRIES
                && second.entries().size() == HotRefill.ENTRIES;
    }

    List<LogEntry> continuation() {
        return second == null ? List.of() : second.entries();
    }

    void complete() {
        first.complete();
        if (second != null) {
            second.complete();
        }
        if (third != null) {
            third.complete();
        }
    }

    void fail(Throwable failure) {
        first.fail(failure);
        if (second != null) {
            second.fail(failure);
        }
        if (third != null) {
            third.fail(failure);
        }
    }

    void release() {
        first.release().run();
        if (second != null) {
            second.release().run();
        }
        if (third != null) {
            third.release().run();
        }
    }

    /**
     * Only previously durable positions may be qualified by the dispatcher.
     * A prefix shorter than the tail must retain its exact quorum decision.
     */
    AppendCommitWindow window(ReplicaStorage storage, long candidate, ReplicaWriteTimeline timeline) {
        long previous = entries.getFirst().index() - 1;
        long committed = storage.log().commitIndex();
        var window = storage.orderedLog() != null && previous > committed
                ? new AppendCommitWindow(committed, previous, timeline) : null;
        if (candidate > 0) {
            if (window == null || candidate <= committed || candidate > previous
                    || (!storage.pipeline() && candidate != previous)) {
                throw new IllegalStateException("invalid commit for previous durable prefix");
            }
            window.offer(candidate);
        }
        return window;
    }

    /**
     * Storage worker only. The physical range is recorded once, including
     * all selected batches. A failed write cannot authorize any of them.
     */
    void persist(ReplicaStorage storage, AppendCommitWindow window, ReplicaWriteTimeline timeline) {
        try {
            timeline.record(Stage.IO_BEGIN, entries);
            if (window != null) {
                storage.orderedLog().appendAtPublication(entries, window);
                window.durable();
            } else {
                storage.log().append(entries);
            }
            timeline.record(Stage.DURABLE, entries);
        } finally {
            release();
        }
    }
}

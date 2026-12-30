package io.hyperraft.runtime.replica;

import io.hyperraft.observability.WriteTimeline.Stage;
import java.util.function.LongSupplier;

/**
 * Carries a quorum-qualified older prefix into one append's metadata publication.
 *
 * <p>The Replica dispatcher alone offers monotonic candidates. The storage worker
 * takes one volatile sample at the layout's publication point. Candidates received too
 * late are covered by the dispatcher's usual post-append quorum check. The worker
 * never reads election, membership or replication state.
 */
final class AppendCommitWindow implements LongSupplier {
    private final long previousCommit;
    private final long previousLast;
    private final ReplicaWriteTimeline timeline;
    private volatile long eligible;
    private long sampled;

    AppendCommitWindow(long previousCommit, long previousLast, ReplicaWriteTimeline timeline) {
        this.previousCommit = previousCommit;
        this.previousLast = previousLast;
        this.timeline = timeline;
        eligible = previousCommit;
        sampled = previousCommit;
    }

    /**
     * Ignores a candidate from a later publication racing owner collection.
     * A current-term check on a newer index cannot qualify an older term by clipping.
     */
    void offer(long candidate) {
        if (candidate > eligible && candidate <= previousLast) {
            eligible = candidate;
        }
    }

    /**
     * Marks the actual handoff only when the worker includes an older commit.
     */
    @Override
    public long getAsLong() {
        sampled = eligible;
        if (advanced()) {
            timeline.record(Stage.COMMIT_SUBMITTED, sampled);
            timeline.record(Stage.COMMIT_IO_BEGIN, sampled);
        }
        return sampled;
    }

    /**
     * Called only by the worker after the new durable metadata is visible.
     */
    void durable() {
        if (advanced()) {
            timeline.record(Stage.COMMIT_DURABLE, sampled);
        }
    }

    /**
     * The owner observes this value after joining the storage completion.
     */
    boolean advanced() {
        return sampled > previousCommit;
    }

    /**
     * Number of prior entries whose commitment became durable in this write.
     */
    long releasedEntries() {
        return sampled - previousCommit;
    }

    long publishedIndex() {
        return sampled;
    }
}

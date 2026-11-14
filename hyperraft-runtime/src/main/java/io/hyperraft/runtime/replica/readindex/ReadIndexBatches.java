package io.hyperraft.runtime.replica.readindex;

import io.hyperraft.core.membership.model.GroupMembership;
import io.hyperraft.runtime.config.ReadSettings;
import io.hyperraft.runtime.failure.RuntimeFailure;
import io.hyperraft.runtime.failure.RuntimeFailure.Reason;
import io.hyperraft.observability.metric.QueueSlot;

import java.util.ArrayDeque;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

/**
 * Owns the admission bound and lifecycle of a replica's ReadIndex batches.
 *
 * <p>The replica dispatcher is the sole owner of the open, queued, and active
 * batches. Completing or invalidating a batch releases its pending-read count.
 */
final class ReadIndexBatches {
    private final Supplier<GroupMembership> membership;
    private final ReadSettings settings;
    private final QueueSlot observation;
    private final ArrayDeque<ReadIndexBatch> queued = new ArrayDeque<>();
    private ReadIndexBatch open;
    private ReadIndexBatch active;
    private int pending;

    ReadIndexBatches(Supplier<GroupMembership> membership, ReadSettings settings) {
        this(membership, settings, QueueSlot.DISABLED);
    }

    ReadIndexBatches(Supplier<GroupMembership> membership, ReadSettings settings,
                     QueueSlot observation) {
        this.membership = membership;
        this.settings = settings;
        this.observation = observation;
    }

    long nextDeadlineNanos() {
        long next = active == null ? Long.MAX_VALUE : active.nextDeadlineNanos();
        if (open != null) {
            next = Math.min(next, Math.min(open.nextDeadlineNanos(),
                    open.sealDeadlineNanos(settings.maxBatchDelay().toNanos())));
        }
        for (ReadIndexBatch batch : queued) {
            next = Math.min(next, batch.nextDeadlineNanos());
        }
        return next;
    }

    boolean empty() {
        return pending == 0;
    }

    ReadIndexBatch active() {
        return active;
    }

    void admit(long deadline, CompletableFuture<Long> result, long now) {
        if (pending >= settings.maxPendingReadsPerGroup()) {
            observation.rejected();
            result.completeExceptionally(new RuntimeFailure(Reason.BACKPRESSURE));
            return;
        }
        if (open == null) {
            open = new ReadIndexBatch(now, membership.get());
        }
        open.add(deadline, result);
        pending++;
        observation.admitted();
        if (open.size() >= settings.maxBatchSize()) {
            seal();
        }
    }

    boolean expire(long now) {
        int before = pending;
        if (open != null) {
            pending -= open.expire(now);
            if (open.empty()) {
                open = null;
            } else if (open.due(now, settings.maxBatchDelay().toNanos())) {
                seal();
            }
        }
        if (active != null) {
            pending -= active.expire(now);
            if (active.empty()) {
                active = null;
            }
        }
        for (var iterator = queued.iterator(); iterator.hasNext(); ) {
            ReadIndexBatch batch = iterator.next();
            pending -= batch.expire(now);
            if (batch.empty()) {
                iterator.remove();
            }
        }
        observation.cleared(before - pending);
        return before != pending;
    }

    ReadIndexBatch startNext() {
        if (active != null || queued.isEmpty()) {
            return null;
        }
        active = queued.removeFirst();
        return active;
    }

    void complete(long readIndex) {
        ReadIndexBatch completed = active;
        active = null;
        pending -= completed.size();
        observation.cleared(completed.size());
        completed.complete(readIndex);
    }

    void invalidate(Reason reason) {
        ArrayDeque<ReadIndexBatch> failed = new ArrayDeque<>(queued);
        if (open != null) {
            failed.addLast(open);
        }
        if (active != null) {
            failed.addLast(active);
        }
        queued.clear();
        open = null;
        active = null;
        observation.cleared(pending);
        pending = 0;
        failed.forEach(batch -> batch.fail(reason));
    }

    private void seal() {
        queued.addLast(open);
        open = null;
    }
}

package io.hyperraft.runtime.replica.readindex;

import io.hyperraft.core.membership.model.Membership;
import io.hyperraft.core.membership.model.GroupMembership;
import io.hyperraft.runtime.config.ReadSettings;
import io.hyperraft.runtime.failure.RuntimeFailure;
import io.hyperraft.runtime.failure.RuntimeFailure.Reason;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

import java.util.ArrayDeque;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

/**
 * Owns the admission bound and lifecycle of a replica's ReadIndex batches.
 *
 * <p>The replica dispatcher is the sole owner of the open, queued, and active
 * batches. Completing or invalidating a batch releases its pending-read count.
 */
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
final class ReadIndexBatches {
    private final Supplier<GroupMembership> membership;
    private final ReadSettings settings;
    private final ArrayDeque<ReadIndexBatch> queued = new ArrayDeque<>();
    private ReadIndexBatch open;
    private ReadIndexBatch active;
    private int pending;

    boolean empty() {
        return pending == 0;
    }

    ReadIndexBatch active() {
        return active;
    }

    void admit(long deadline, CompletableFuture<Long> result, long now) {
        if (pending >= settings.maxPendingReadsPerGroup()) {
            result.completeExceptionally(new RuntimeFailure(Reason.BACKPRESSURE));
            return;
        }
        if (open == null) {
            open = new ReadIndexBatch(now, membership.get());
        }
        open.add(deadline, result);
        pending++;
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
        pending = 0;
        failed.forEach(batch -> batch.fail(reason));
    }

    private void seal() {
        queued.addLast(open);
        open = null;
    }
}

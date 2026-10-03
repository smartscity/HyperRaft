package io.hyperraft.runtime.state;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Coalesces notifications into one queued or executing apply command per Group.
 */
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
final class CommittedApply implements StateWork {
    private final ApplyGroup group;
    private final StateStripe stripe;
    private final int maxEntries;
    private final AtomicBoolean pending = new AtomicBoolean();

    void request() {
        if (!stripe.running() || !group.hasCommittedWork() || !pending.compareAndSet(false, true)) {
            return;
        }
        if (!stripe.offer(this)) {
            release();
            if (stripe.running()) {
                throw new IllegalStateException("bounded apply queue invariant violated");
            }
        }
    }

    @Override
    public void execute() {
        try {
            group.applyCommitted(stripe::running, maxEntries);
        } finally {
            release();
        }
        request();
    }

    @Override
    public void discard() {
        release();
    }

    ApplyView view() {
        return group.view(pending.get());
    }

    CommittedEntryApplier applier() {
        return group.applier();
    }

    void restore(long replayedIndex) {
        group.restore(replayedIndex);
    }

    <R> CompletableFuture<R> query(Callable<R> callback, long deadlineNanos) {
        return stripe.query(new StateQuery<>(group, stripe, callback, deadlineNanos));
    }

    void stop() {
        group.stop();
    }

    private void release() {
        pending.compareAndSet(true, false);
    }
}

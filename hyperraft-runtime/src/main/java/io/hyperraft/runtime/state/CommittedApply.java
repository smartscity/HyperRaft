package io.hyperraft.runtime.state;

import io.hyperraft.core.snapshot.SnapshotImage;
import io.hyperraft.core.state.SnapshotStateMachine;
import io.hyperraft.runtime.failure.RuntimeFailure;
import io.hyperraft.runtime.failure.RuntimeFailure.Reason;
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
    private final AtomicBoolean progressPending = new AtomicBoolean();
    private final StateRetirement retirement = new StateRetirement();
    private long queuedAt;

    void request() {
        if (!stripe.running() || !group.hasCommittedWork() || !pending.compareAndSet(false, true)) {
            return;
        }
        queuedAt = stripe.queuedAt();
        if (!stripe.offerApply(this)) {
            release();
            if (stripe.running()) {
                throw new IllegalStateException("bounded apply queue invariant violated");
            }
        }
    }

    @Override
    public void execute() {
        try {
            stripe.dequeued(queuedAt);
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

    void invalidateWrites() {
        group.invalidateWrites();
    }

    WriteApplication reserveWrite(long deadline, java.util.function.BooleanSupplier eligible) {
        return group.reserveWrite(deadline, eligible);
    }

    ApplyView view() {
        return group.view(pending.get());
    }

    io.hyperraft.transport.rpc.AdminReplicaState.Apply progress() {
        var sample = group.progress();
        if (sample.ageMillis() >= 5_000 && stripe.running()
                && progressPending.compareAndSet(false, true)) {
            var work = new ApplyProgressWork(group, progressPending);
            if (!stripe.offer(work)) {
                work.discard();
            }
        }
        return sample;
    }

    CommittedEntryApplier applier() {
        return group.applier();
    }

    void restore(long replayedIndex) {
        group.restore(replayedIndex);
    }

    CompletableFuture<SnapshotCapture> capture(SnapshotStateMachine machine) {
        SnapshotCaptureWork work = new SnapshotCaptureWork(group, machine);
        if (!stripe.offer(work)) {
            work.result().completeExceptionally(new RuntimeFailure(Reason.BACKPRESSURE));
        }
        return work.result();
    }

    CompletableFuture<Boolean> beginInstall(long snapshotIndex) {
        SnapshotFreezeWork work = new SnapshotFreezeWork(group, snapshotIndex);
        if (!stripe.offer(work)) {
            work.result().completeExceptionally(new RuntimeFailure(Reason.BACKPRESSURE));
        }
        return work.result();
    }

    CompletableFuture<Void> completeInstall(
            SnapshotStateMachine machine, SnapshotImage image, long index) {
        SnapshotRestoreWork work = new SnapshotRestoreWork(group, machine, image, index);
        if (!stripe.offer(work)) {
            work.result().completeExceptionally(new RuntimeFailure(Reason.BACKPRESSURE));
        }
        work.result().thenRun(this::request);
        return work.result();
    }

    <R> CompletableFuture<R> query(Callable<R> callback, long deadlineNanos) {
        return stripe.query(new StateQuery<>(group, stripe, callback, deadlineNanos));
    }

    void stop() {
        group.stop();
    }

    /**
     * Stops this Group and queues its one State resource-retirement barrier.
     *
     * <p>The roster calls this only when removing the registered lifetime.
     * The caller waits outside State and protocol workers before closing storage.
     */
    CompletableFuture<Void> stopAndDrain() {
        group.stop();
        return stripe.retire(retirement);
    }

    private void release() {
        pending.compareAndSet(true, false);
    }
}

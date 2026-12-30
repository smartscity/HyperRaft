package io.hyperraft.runtime.replica;

import io.hyperraft.observability.WriteTimeline.Stage;
import io.hyperraft.storage.log.PrefixCommitStorage;
import java.util.concurrent.atomic.AtomicReference;

/**
 * One already submitted commit of the entire durable leader tail.
 *
 * <p>The dispatcher may attach one immutable next batch before the storage
 * worker takes its command. The worker never waits for a carrier, inspects
 * protocol state or runs callbacks. Only a successful join transfers byte
 * credits and completion ownership away from the reservation.
 */
final class TailCommitSlot implements Runnable {
    private final PrefixCommitStorage log;
    private final long qualified;
    private final Runnable standalone;
    private final AtomicReference<Runnable> command;
    private LeaderPublication attached;
    private StorageExecution staged;

    TailCommitSlot(PrefixCommitStorage log, Runnable standalone) {
        this.log = log;
        qualified = log.lastIndex();
        this.standalone = standalone;
        command = new AtomicReference<>(standalone);
    }

    /**
     * Keeps the unsubmitted command until this dispatch turn finishes.
     * No other protocol turn may start behind an unflushed operation.
     */
    void stage(StorageExecution execution) {
        if (staged != null) {
            throw new IllegalStateException("tail command already staged");
        }
        staged = execution;
    }

    boolean awaitingDispatch() {
        return staged != null;
    }

    /**
     * Submission transfers byte release to the worker. A rejected command
     * never ran and remains the dispatcher's responsibility.
     */
    void dispatch(PublicationLane lane, java.util.concurrent.Executor fallback) {
        try {
            lane.execute(staged, fallback);
            staged = null;
        } catch (RuntimeException | Error failure) {
            cancel(failure);
            throw failure;
        }
    }

    /**
     * Settles only work that never reached an executor. Receipt failure is
     * still handled by the operation owner when it detaches the slot.
     */
    void cancel(Throwable cause) {
        StorageExecution execution = staged;
        if (execution != null) {
            staged = null;
            command.set(null);
            try {
                if (attached != null) {
                    attached.release();
                }
            } finally {
                execution.outcome().completeExceptionally(cause);
            }
        }
    }

    /**
     * The owner has already checked the current term and sent the ordinary
     * peer offers. The old qualification cannot include this batch.
     */
    boolean attach(LeaderPublication batch, ReplicaWriteTimeline timeline) {
        if (command.get() != standalone || batch.second() != null
                || batch.entries().getFirst().index() != qualified + 1) {
            return false;
        }
        if (!command.compareAndSet(standalone, () -> persist(batch, timeline))) {
            return false;
        }
        attached = batch;
        return true;
    }

    /**
     * Worker acquisition seals this operation even when no carrier is ready.
     */
    @Override
    public void run() {
        command.getAndSet(null).run();
    }

    private void persist(LeaderPublication batch, ReplicaWriteTimeline timeline) {
        try {
            timeline.record(Stage.IO_BEGIN, batch.entries());
            timeline.record(Stage.COMMIT_IO_BEGIN, qualified);
            log.appendAtPublication(batch.entries(), () -> qualified);
            timeline.record(Stage.COMMIT_DURABLE, qualified);
            timeline.record(Stage.DURABLE, batch.entries());
        } finally {
            batch.release();
        }
    }

    /**
     * Dispatcher only. No later reservation may derive an index from the
     * old tail after the slot takes responsibility for an append.
     */
    boolean occupied() {
        return attached != null;
    }

    void complete() {
        if (attached != null) {
            attached.complete();
        }
    }

    void fail(Throwable failure) {
        if (attached != null) {
            attached.fail(failure);
        }
    }
}

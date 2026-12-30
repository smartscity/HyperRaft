package io.hyperraft.runtime.replica;

import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.locks.LockSupport;

/**
 * Single-command handoff to the existing shared managed writer.
 *
 * <p>The monitor serializes admission and sealing only. It is never
 * held over disk I/O, future completion or the fallback executor. The
 * command remains in the slot until its I/O returns, so another Group
 * can bypass a slow force instead of queuing behind it.
 */
final class PublicationHandoff {
    private enum State {
        NEW,
        RUNNING,
        SEALED
    }

    private final Runnable release = this::release;
    private volatile State state = State.NEW;
    private volatile StorageExecution slot;
    private volatile Thread waiter;

    /**
     * Start the consumer lazily. Launch rejection leaves the slot empty.
     * The executor is the lane's managed, asynchronous worker.
     */
    synchronized boolean offer(StorageExecution execution, Executor worker) {
        if (state == State.SEALED) {
            throw new RejectedExecutionException("publication lane closed");
        }
        if (slot != null) {
            return false;
        }
        if (state == State.NEW) {
            worker.execute(this::drain);
            state = State.RUNNING;
        }
        slot = execution;
        LockSupport.unpark(waiter);
        return true;
    }

    /**
     * Sealing prevents further admission. An already accepted command
     * runs even if the consumer has yet to start.
     */
    synchronized void seal() {
        state = State.SEALED;
        LockSupport.unpark(waiter);
    }

    private void drain() {
        StorageExecution work;
        while ((work = awaitCommand()) != null) {
            work.run(release);
        }
    }

    /**
     * Only the consumer releases a nonempty slot. If the offer precedes
     * waiter registration the second slot read sees it. Later offers leave
     * a permit, including in the interval just before park. A seal must be
     * read before the last slot read so it cannot hide accepted work.
     */
    private StorageExecution awaitCommand() {
        while (slot == null) {
            waiter = Thread.currentThread();
            if (state == State.SEALED) {
                waiter = null;
                Thread.interrupted();
                return slot;
            }
            if (slot == null) {
                LockSupport.park(this);
            }
            waiter = null;
            // An idle interrupt is a wakeup, never a cancellation of I/O.
            Thread.interrupted();
        }
        return slot;
    }

    /**
     * Clear the claim before exposing the outcome to the dispatcher.
     * A successor arriving during notification remains visible on reentry.
     */
    private void release() {
        slot = null;
    }
}

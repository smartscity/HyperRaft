package io.hyperraft.runtime.state;

import java.io.Serial;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.AbstractQueuedSynchronizer;
import java.util.concurrent.locks.LockSupport;

/**
 * Controls how the sole State worker waits after an empty mailbox drain.
 * The mailbox and the stripe lifecycle remain authoritative on every return.
 */
interface StateStripeIdle {
    /**
     * Samples the option once per stripe. Polling carries no per-worker state.
     */
    static StateStripeIdle select() {
        return Boolean.getBoolean("hyperraft.experimental.applyWakeup")
                ? new Signalled() : Polling.INSTANCE;
    }

    /**
     * Announces successful publication or closed admission from any thread.
     */
    void signal();

    /**
     * Waits for a notification or the bounded fallback on the State worker only.
     */
    void awaitWork() throws InterruptedException;

    enum Polling implements StateStripeIdle {
        INSTANCE;

        @Override
        public void signal() {
            // The default worker observes work on its next poll.
        }

        @Override
        public void awaitWork() {
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(1));
        }
    }

    /**
     * A binary permit shared by all producers of one stripe. A publication
     * between the empty drain and the wait remains visible until consumed.
     *
     * <p>Every signal publishes the same ready state and can wake the sole
     * waiter. A producer suspended during signalling cannot prevent another
     * producer from waking it. The timed fallback covers a producer delayed
     * between mailbox publication and signalling.
     */
    final class Signalled extends AbstractQueuedSynchronizer implements StateStripeIdle {
        @Serial
        private static final long serialVersionUID = 1L;

        @Override
        public void signal() {
            release(1);
        }

        @Override
        public void awaitWork() throws InterruptedException {
            tryAcquireNanos(1, TimeUnit.MILLISECONDS.toNanos(10));
        }

        @Override
        protected boolean tryRelease(int ignored) {
            setState(1);
            return true;
        }

        @Override
        protected boolean tryAcquire(int ignored) {
            return compareAndSetState(1, 0);
        }
    }
}

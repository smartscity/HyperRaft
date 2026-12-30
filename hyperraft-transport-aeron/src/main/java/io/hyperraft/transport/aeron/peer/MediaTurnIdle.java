package io.hyperraft.transport.aeron.peer;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.LockSupport;
import org.agrona.concurrent.IdleStrategy;

/**
 * Idle policy for the single embedded shared media runner. A successful
 * local publication can interrupt the pause. Inbound UDP and timers have
 * no local producer, so even a completely quiet driver wakes periodically.
 */
final class MediaTurnIdle implements IdleStrategy {
    private final long activeNanos;
    private final long quietNanos;
    private final AtomicBoolean pending = new AtomicBoolean();
    private volatile Thread waiter;
    private long pause;

    MediaTurnIdle(long activeNanos, long quietNanos) {
        this.activeNanos = activeNanos;
        this.quietNanos = quietNanos;
        reset();
    }

    /**
     * Single poller. A hint conveys neither delivery nor replication success.
     */
    void published() {
        if (!pending.getAndSet(true)) {
            LockSupport.unpark(waiter);
        }
    }

    @Override
    public void idle(int workCount) {
        if (workCount > 0) {
            reset();
        } else {
            idle();
        }
    }

    /**
     * Register before consuming the hint. A later publication either leaves
     * a park permit or is covered by the next pass. Spurious wakeups are safe.
     */
    @Override
    public void idle() {
        waiter = Thread.currentThread();
        try {
            if (pending.getAndSet(false)) {
                reset();
            } else {
                LockSupport.parkNanos(this, pause);
                pause = Math.min(quietNanos, pause * 2);
            }
        } finally {
            waiter = null;
        }
    }

    @Override
    public void reset() {
        pause = activeNanos;
    }
}

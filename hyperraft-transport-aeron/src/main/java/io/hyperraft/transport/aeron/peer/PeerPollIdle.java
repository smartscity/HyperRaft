package io.hyperraft.transport.aeron.peer;

import java.util.concurrent.locks.LockSupport;

/**
 * Selects a bounded pause for the single peer poller. Remote traffic still
 * needs polling. A local producer can wake an empty poller immediately.
 *
 * <p>The caller arms and signals under the outbound admission lock. Only the
 * poller tracks empty passes. A signal before park leaves one permit and
 * never registers a native publication or completes an offer.
 */
final class PeerPollIdle {
    private static final long ACTIVE_NANOS = 100_000;
    private static final long QUIET_NANOS = 250_000;
    private static final int QUIET_AFTER = 4;

    private final boolean adaptive;
    private Thread waiter;
    private int emptyPasses;

    PeerPollIdle(boolean adaptive) {
        this.adaptive = adaptive;
    }

    /**
     * Called while snapshotting outstanding offers, before unlocking.
     */
    void arm(boolean empty) {
        waiter = adaptive && empty ? Thread.currentThread() : null;
    }

    /**
     * Releases the thread reference on admission or close.
     */
    void signal() {
        if (waiter != null) {
            LockSupport.unpark(waiter);
            waiter = null;
        }
    }

    /**
     * Progress never parks. An aborted fragment or unsettled offer uses
     * the original retry cadence even after a long quiet interval.
     */
    long pauseNanos(boolean progress, boolean retry) {
        if (progress || retry || !adaptive) {
            emptyPasses = 0;
            return progress ? 0 : ACTIVE_NANOS;
        }
        if (emptyPasses < QUIET_AFTER) {
            emptyPasses++;
            return ACTIVE_NANOS;
        }
        return QUIET_NANOS;
    }
}

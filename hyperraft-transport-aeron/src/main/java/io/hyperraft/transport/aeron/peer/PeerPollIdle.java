package io.hyperraft.transport.aeron.peer;

import io.aeron.driver.MediaDriver;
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
    private PeerDriverProgress driver;
    private Thread waiter;
    private int emptyPasses;

    PeerPollIdle(boolean adaptive) {
        this.adaptive = adaptive;
    }

    /**
     * Installs the optional embedded-driver hint before publishing the running
     * transport and submitting the single poller.
     */
    void observe(MediaDriver.Context context) {
        if (adaptive) {
            driver = PeerDriverProgress.install(context);
        }
    }

    /**
     * Notify only the embedded runner when a publication accepts bytes.
     */
    void published() {
        if (driver != null) {
            driver.published();
        }
    }

    /**
     * Consumes prior hints before examining either direction.
     */
    void beginTurn() {
        if (driver != null) {
            driver.beginTurn();
        }
    }

    /**
     * Quiet turns can wait for either direction. Retried work never depends
     * on progress in a separate component.
     */
    void afterTurn(boolean progress, boolean retry) {
        if (driver != null && !progress && !retry) {
            driver.awaitProgress();
            return;
        }
        long pause = pauseNanos(progress, retry);
        if (pause != 0) {
            LockSupport.parkNanos(pause);
        }
    }

    /**
     * Called while snapshotting outstanding offers, before unlocking.
     */
    void arm(boolean empty) {
        waiter = adaptive && driver == null && empty ? Thread.currentThread() : null;
    }

    /**
     * Releases the thread reference on admission or close.
     */
    void signal() {
        if (driver != null) {
            driver.signal();
        } else if (waiter != null) {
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

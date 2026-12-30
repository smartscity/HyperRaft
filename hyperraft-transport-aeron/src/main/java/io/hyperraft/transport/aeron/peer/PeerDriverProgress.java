package io.hyperraft.transport.aeron.peer;

import io.aeron.driver.Configuration;
import io.aeron.driver.MediaDriver;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.LockSupport;
import lombok.RequiredArgsConstructor;
import org.agrona.concurrent.IdleStrategy;

/**
 * Hints to the single peer poller when its embedded shared driver makes
 * progress. The driver still runs its normal idle strategy. A hint carries
 * no data, credit, ordering or acknowledgement semantics.
 */
@RequiredArgsConstructor
final class PeerDriverProgress implements IdleStrategy {
    static final long WATCHDOG_NANOS = 1_000_000L;

    private final IdleStrategy delegate;
    private final long watchdogNanos;
    private final AtomicBoolean pending = new AtomicBoolean();
    private volatile Thread waiter;

    /**
     * Decorates only a transport-owned driver using the default strategy.
     * Leave application-provided settings under their original owner.
     */
    static PeerDriverProgress install(MediaDriver.Context context) {
        if (context.sharedIdleStrategy() != null
                || System.getProperty(Configuration.SHARED_IDLE_STRATEGY_PROP_NAME) != null) {
            return null;
        }
        IdleStrategy idle = Boolean.getBoolean("hyperraft.experimental.coordinatedWrites")
                ? new MediaTurnIdle(32_000L, 250_000L)
                : Configuration.agentIdleStrategy(Configuration.SHARED_IDLE_STRATEGY_DEFAULT, null);
        var progress = new PeerDriverProgress(idle, WATCHDOG_NANOS);
        context.sharedIdleStrategy(progress);
        return progress;
    }

    /**
     * Called immediately before polling. Events preceding this point are
     * covered by the upcoming subscription poll and outbound snapshot.
     */
    void beginTurn() {
        pending.set(false);
    }

    /**
     * Coalesces hints until the next poll. No callback, queue operation or
     * outbound lock may block the media thread here.
     */
    void signal() {
        if (!pending.getAndSet(true)) {
            LockSupport.unpark(waiter);
        }
    }

    /**
     * Registers before checking for progress since the poll began. A late
     * signal leaves a permit. The watchdog covers work with no driver hint.
     * Only the peer poller calls this, never the driver.
     */
    void awaitProgress() {
        waiter = Thread.currentThread();
        try {
            if (!pending.get()) {
                LockSupport.parkNanos(this, watchdogNanos);
            }
        } finally {
            waiter = null;
        }
    }

    /**
     * Reverse hint from the transport to its own media driver.
     */
    void published() {
        if (delegate instanceof MediaTurnIdle media) {
            media.published();
        }
    }

    @Override
    public void idle(int workCount) {
        if (workCount > 0) {
            signal();
        }
        delegate.idle(workCount);
    }

    @Override
    public void idle() {
        delegate.idle();
    }

    @Override
    public void reset() {
        delegate.reset();
    }
}

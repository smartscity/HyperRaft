package io.hyperraft.transport.aeron.peer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.LockSupport;
import org.junit.jupiter.api.Test;

/**
 * Exercises the poller and producer handoff without wall-clock latency assertions.
 */
final class PeerPollIdleTest {
    @Test
    void backoffIsCappedAndAbortsAndUnsettledOffersUseTheOriginalRetryInterval() {
        var adaptive = new PeerPollIdle(true);
        var fixed = new PeerPollIdle(false);
        for (int i = 0; i < 20; i++) {
            assertEquals(i < 4 ? 100_000 : 250_000, adaptive.pauseNanos(false, false));
            assertEquals(100_000, fixed.pauseNanos(false, false));
        }
        assertEquals(100_000, adaptive.pauseNanos(false, true));
        assertEquals(100_000, adaptive.pauseNanos(false, false));
        assertEquals(0, adaptive.pauseNanos(true, true));
        assertEquals(0, fixed.pauseNanos(true, false));
    }

    @Test
    void offerBetweenEmptyCheckAndParkLeavesAPermit() throws Exception {
        var idle = new PeerPollIdle(true);
        var armed = new CountDownLatch(1);
        var published = new AtomicBoolean();
        try (var executor = Executors.newSingleThreadExecutor()) {
            var poll = executor.submit(() -> {
                synchronized (idle) {
                    idle.arm(true);
                }
                armed.countDown();
                while (!published.get() && !Thread.currentThread().isInterrupted()) {
                    Thread.onSpinWait();
                }
                LockSupport.park(idle);
                return !Thread.currentThread().isInterrupted();
            });
            try {
                assertTrue(armed.await(3, TimeUnit.SECONDS));
                synchronized (idle) {
                    idle.signal();
                    published.set(true);
                }
                assertTrue(poll.get(3, TimeUnit.SECONDS));
            } finally {
                poll.cancel(true);
            }
        }
    }
}

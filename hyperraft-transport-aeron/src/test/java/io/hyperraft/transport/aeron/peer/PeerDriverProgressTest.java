package io.hyperraft.transport.aeron.peer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.aeron.driver.Configuration;
import io.aeron.driver.MediaDriver;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;
import org.agrona.concurrent.IdleStrategy;
import org.agrona.concurrent.NoOpIdleStrategy;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;

/**
 * Tests notification races with a long watchdog on the waiting side. No
 * scheduling assumption is made about how soon a worker actually runs.
 */
@ResourceLock(Resources.SYSTEM_PROPERTIES)
final class PeerDriverProgressTest {
    private static final long LONG_WAIT = TimeUnit.SECONDS.toNanos(30);

    @Test
    void publicationWakesTheDriverBeforeAndDuringItsQuietWait() throws Exception {
        var media = new MediaTurnIdle(LONG_WAIT, LONG_WAIT);
        var progress = new PeerDriverProgress(media, LONG_WAIT);
        var owner = new AtomicReference<Thread>();
        try (var pool = Executors.newSingleThreadExecutor()) {
            progress.published();
            progress.published();
            var task = pool.submit(() -> {
                progress.idle(1);
                progress.idle(0);
                owner.set(Thread.currentThread());
                do {
                    progress.idle();
                } while (!Thread.currentThread().isInterrupted() && owner.get() != null);
                return LockSupport.getBlocker(Thread.currentThread());
            });
            try {
                awaitPark(owner, media);
                owner.set(null);
                progress.published();
                assertNull(task.get(3, TimeUnit.SECONDS));
            } finally {
                task.cancel(true);
            }
        }
    }

    @Test
    void localAndMediaHintsBeforeParkAreConsumedByTheCurrentTurn() throws Exception {
        var progress = new PeerDriverProgress(NoOpIdleStrategy.INSTANCE, LONG_WAIT);
        try (var pool = Executors.newSingleThreadExecutor()) {
            var task = pool.submit(() -> {
                progress.beginTurn();
                progress.idle(1);
                progress.idle(2);
                progress.awaitProgress();
                progress.beginTurn();
                progress.signal();
                progress.awaitProgress();
            });
            try {
                task.get(3, TimeUnit.SECONDS);
            } finally {
                task.cancel(true);
            }
        }
    }

    @Test
    void positiveWorkWakesARegisteredPollerAndOldHintsDoNotCarryIntoNextTurn() throws Exception {
        var progress = new PeerDriverProgress(NoOpIdleStrategy.INSTANCE, LONG_WAIT);
        var owner = new AtomicReference<Thread>();
        try (var pool = Executors.newSingleThreadExecutor()) {
            progress.signal();
            var task = pool.submit(() -> {
                owner.set(Thread.currentThread());
                progress.beginTurn();
                progress.idle(0);
                do {
                    progress.awaitProgress();
                } while (!Thread.currentThread().isInterrupted() && owner.get() != null);
                // Capture the poller's blocker before this worker returns to the executor queue.
                return LockSupport.getBlocker(Thread.currentThread());
            });
            try {
                awaitPark(owner, progress);
                owner.set(null);
                progress.idle(3);
                assertNull(task.get(3, TimeUnit.SECONDS));
            } finally {
                task.cancel(true);
            }
        }
    }

    @Test
    void watchdogReturnsWithoutAHintAndInterruptionIsPreserved() {
        var progress = new PeerDriverProgress(NoOpIdleStrategy.INSTANCE, 1);
        progress.beginTurn();
        progress.awaitProgress();
        Thread.currentThread().interrupt();
        try {
            progress.beginTurn();
            progress.awaitProgress();
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void explicitPolicyAndDisabledDispatchAreUntouched() {
        String property = Configuration.SHARED_IDLE_STRATEGY_PROP_NAME;
        String old = System.clearProperty(property);
        try {
            var untouched = new MediaDriver.Context();
            new PeerPollIdle(false).observe(untouched);
            assertNull(untouched.sharedIdleStrategy());
            var override = new MediaDriver.Context().sharedIdleStrategy(NoOpIdleStrategy.INSTANCE);
            assertNull(PeerDriverProgress.install(override));
            assertSame(NoOpIdleStrategy.INSTANCE, override.sharedIdleStrategy());
            System.setProperty(property, "caller-controlled");
            assertNull(PeerDriverProgress.install(untouched));
            assertNull(untouched.sharedIdleStrategy());
        } finally {
            if (old == null) {
                System.clearProperty(property);
            } else {
                System.setProperty(property, old);
            }
        }
    }

    @Test
    void decorationForwardsEveryDutyAndReset() {
        class Recording implements IdleStrategy {
            private int sum;
            private int empty;
            private int resets;

            public void idle(int work) {
                sum += work;
            }

            public void idle() {
                empty++;
            }

            public void reset() {
                resets++;
            }
        }
        var delegate = new Recording();
        var progress = new PeerDriverProgress(delegate, LONG_WAIT);
        progress.idle(7);
        progress.idle();
        progress.reset();
        assertEquals(7, delegate.sum);
        assertEquals(1, delegate.empty);
        assertEquals(1, delegate.resets);
    }

    private static void awaitPark(AtomicReference<Thread> owner, Object expected) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
        while (System.nanoTime() < deadline) {
            Thread thread = owner.get();
            if (thread != null && LockSupport.getBlocker(thread) == expected) {
                return;
            }
            LockSupport.parkNanos(100_000);
        }
        throw new AssertionError("poller did not register its quiet wait");
    }
}

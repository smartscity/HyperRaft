package io.hyperraft.runtime.state;

import static org.junit.jupiter.api.Assertions.*;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.storage.log.FileLogStorage;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;

/**
 * Repeats the mailbox shutdown, interruption and failure contracts with
 * notifications enabled. Permit tests do not depend on sub-millisecond timing.
 */
@Timeout(15)
@ResourceLock(Resources.SYSTEM_PROPERTIES)
final class StateStripeWakeupTest extends StateStripeMailboxTest {
    private static final String OPTION = "hyperraft.experimental.applyWakeup";
    private String previous;

    @BeforeEach
    void enable() {
        previous = System.setProperty(OPTION, "true");
    }

    @AfterEach
    void restore() {
        if (previous == null) {
            System.clearProperty(OPTION);
        } else {
            System.setProperty(OPTION, previous);
        }
    }

    @Test
    void concurrentPublicationsBeforeWaitRetainExactlyOnePermitPerStripe() throws Exception {
        var idle = assertInstanceOf(StateStripeIdle.Signalled.class, StateStripeIdle.select());
        var other = assertInstanceOf(StateStripeIdle.Signalled.class, StateStripeIdle.select());
        System.clearProperty(OPTION);
        assertSame(StateStripeIdle.Polling.INSTANCE, StateStripeIdle.select());
        try (var producers = Executors.newFixedThreadPool(2)) {
            Runnable publish = () -> {
                for (int index = 0; index < 256; index++) {
                    idle.signal();
                }
            };
            var first = producers.submit(publish);
            var second = producers.submit(publish);
            first.get(3, TimeUnit.SECONDS);
            second.get(3, TimeUnit.SECONDS);
        }
        assertFalse(other.tryAcquireNanos(1, 0));
        assertTrue(idle.tryAcquireNanos(1, 0));
        assertFalse(idle.tryAcquireNanos(1, 0));
        idle.signal();
        idle.awaitWork();
        assertFalse(idle.tryAcquireNanos(1, 0));
    }

    @Test
    void notificationReleasesAnAlreadyWaitingConsumer() throws Exception {
        var idle = assertInstanceOf(StateStripeIdle.Signalled.class, StateStripeIdle.select());
        try (var worker = Executors.newSingleThreadExecutor()) {
            var acquired = worker.submit(() -> idle.tryAcquireNanos(1, TimeUnit.SECONDS.toNanos(5)));
            try {
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
                while (!idle.hasQueuedThreads() && System.nanoTime() < deadline) {
                    LockSupport.parkNanos(100_000);
                }
                assertTrue(idle.hasQueuedThreads());
                idle.signal();
                assertTrue(acquired.get(3, TimeUnit.SECONDS));
                assertFalse(idle.tryAcquireNanos(1, 0));
            } finally {
                acquired.cancel(true);
            }
        }
    }

    @Test
    void coldGroupAndQueryRunBeforeReentrantHotApply(@TempDir Path root) throws Exception {
        var failed = new AtomicReference<Throwable>();
        var stripe = new StateStripe(0, 2, 1, failed::set);
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var secondApplied = new CountDownLatch(1);
        var hot = new CommittedApply(group(root, "hot", entry -> {
            if (entry.index() == 1) {
                entered.countDown();
                assertTrue(release.await(5, TimeUnit.SECONDS));
            } else {
                secondApplied.countDown();
            }
        }), stripe, 1);
        var cold = new CommittedApply(group(root, "cold", entry -> {}), stripe, 1);
        try (var worker = Executors.newSingleThreadExecutor()) {
            try {
                stripe.start(worker);
                hot.request();
                assertTrue(entered.await(3, TimeUnit.SECONDS));
                hot.request();
                cold.request();
                var positions = hot.query(
                        () -> List.of(hot.view().appliedIndex(), cold.view().appliedIndex()), Long.MAX_VALUE);
                release.countDown();
                assertEquals(List.of(1L, 1L), positions.get(3, TimeUnit.SECONDS));
                assertTrue(secondApplied.await(3, TimeUnit.SECONDS));
                assertEquals(2L, hot.query(() -> hot.view().appliedIndex(), Long.MAX_VALUE)
                        .get(3, TimeUnit.SECONDS));
                assertNull(failed.get());
            } finally {
                release.countDown();
                stripe.quiesce();
                stripe.awaitStopped();
            }
        }
        assertEquals(0, stripe.pendingWork());
    }

    private static ApplyGroup group(Path root, String name, CommittedEntryApplier applier) {
        var id = new GroupId(name);
        var log = new FileLogStorage(root, new NodeId("local"), id);
        log.append(List.of(new LogEntry(1, 1, new byte[] {1}), new LogEntry(2, 1, new byte[] {2})));
        log.commit(2);
        return new ApplyGroup(id, log, applier, 0);
    }
}

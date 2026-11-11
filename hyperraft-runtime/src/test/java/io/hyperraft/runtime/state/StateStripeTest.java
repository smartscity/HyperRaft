package io.hyperraft.runtime.state;

import static org.junit.jupiter.api.Assertions.*;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.runtime.failure.RuntimeFailure;
import io.hyperraft.storage.log.FileLogStorage;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

@Timeout(10)
final class StateStripeTest {
    private static final GroupId GROUP = new GroupId("group");

    @Test
    void committedApplyAndQueryRunOnTheSameStripeOwner(@TempDir Path directory)
            throws Exception {
        var log = new FileLogStorage(directory, new NodeId("node"), GROUP);
        log.append(new io.hyperraft.core.log.LogEntry(1, 1, new byte[] {7}));
        log.commit(1);
        AtomicLong applyThread = new AtomicLong(-1);
        try (var pool = Executors.newSingleThreadExecutor();
                var coordinator = new ApplyCoordinator(Map.of(GROUP, log),
                        Map.of(GROUP, entry -> applyThread.set(Thread.currentThread().threadId())),
                        1)) {
            coordinator.start(pool);
            coordinator.request(GROUP);
            long queryThread = coordinator.query(GROUP,
                    () -> Thread.currentThread().threadId(), Long.MAX_VALUE)
                    .get(2, TimeUnit.SECONDS);
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
            while (applyThread.get() < 0 && System.nanoTime() < deadline) {
                java.util.concurrent.locks.LockSupport.parkNanos(100_000);
            }
            assertNotEquals(-1, applyThread.get());
            assertEquals(applyThread.get(), queryThread);
            assertNotEquals(Thread.currentThread().threadId(), queryThread);
            assertEquals(1, coordinator.view(GROUP).appliedIndex());
        }
    }

    @Test
    void queuedQueriesAreBoundedAndCancelledWorkReturnsItsCredit(@TempDir Path directory)
            throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try (var pool = Executors.newSingleThreadExecutor();
             var apply = coordinator(directory)) {
            apply.start(pool);
            try {
                var running = apply.query(GROUP, () -> {
                    entered.countDown();
                    release.await();
                    return 1;
                }, Long.MAX_VALUE);
                assertTrue(entered.await(2, TimeUnit.SECONDS));
                var queued = apply.query(GROUP, () -> fail("cancelled query ran"), Long.MAX_VALUE);
                var rejected = apply.query(GROUP, () -> 3, Long.MAX_VALUE);
                assertInstanceOf(RejectedExecutionException.class,
                        assertThrows(ExecutionException.class,
                                () -> rejected.get(2, TimeUnit.SECONDS)).getCause());
                queued.cancel(false);
                release.countDown();
                assertEquals(1, running.get(2, TimeUnit.SECONDS));
                // Admission becomes available when the worker drains the cancelled command.
                long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
                CompletableFuture<Integer> next;
                do {
                    next = apply.query(GROUP, () -> 4, Long.MAX_VALUE);
                    if (!next.isCompletedExceptionally()) {
                        break;
                    }
                    java.util.concurrent.locks.LockSupport.parkNanos(100_000);
                } while (System.nanoTime() < until);
                assertEquals(4, next.get(2, TimeUnit.SECONDS));
            } finally {
                release.countDown();
            }
        }
    }

    @Test
    void shutdownRejectsAcceptedQueuedQueryAndNeverRunsItsCallback(@TempDir Path directory)
            throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try (var pool = Executors.newSingleThreadExecutor();
             var closer = Executors.newSingleThreadExecutor();
             var apply = coordinator(directory)) {
            apply.start(pool);
            try {
                var running = apply.query(GROUP, () -> {
                    entered.countDown();
                    release.await();
                    return 1;
                }, Long.MAX_VALUE);
                assertTrue(entered.await(2, TimeUnit.SECONDS));
                var queued = apply.query(GROUP, () -> fail("shutdown query ran"), Long.MAX_VALUE);
                var closing = closer.submit(apply::close);
                // Await quiescence through admission: a full queue rejects with BACKPRESSURE,
                // while a quiesced stripe rejects with SERVER_STOPPED.
                long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
                Throwable rejection;
                do {
                    rejection = assertThrows(ExecutionException.class,
                            () -> apply.query(GROUP, () -> 2, Long.MAX_VALUE)
                                    .get(2, TimeUnit.SECONDS)).getCause();
                    if (rejection instanceof RuntimeFailure) {
                        break;
                    }
                    java.util.concurrent.locks.LockSupport.parkNanos(100_000);
                } while (System.nanoTime() < until);
                assertEquals(RuntimeFailure.Reason.SERVER_STOPPED,
                        assertInstanceOf(RuntimeFailure.class, rejection).reason());
                release.countDown();
                running.get(2, TimeUnit.SECONDS);
                closing.get(2, TimeUnit.SECONDS);
                RuntimeFailure failure = assertInstanceOf(RuntimeFailure.class,
                        assertThrows(ExecutionException.class,
                                () -> queued.get(2, TimeUnit.SECONDS)).getCause());
                assertEquals(RuntimeFailure.Reason.SERVER_STOPPED, failure.reason());
            } finally {
                release.countDown();
            }
        }
    }

    @Test
    void rejectedWorkerStartClosesAdmission(@TempDir Path directory) {
        try (var pool = Executors.newSingleThreadExecutor();
             var apply = coordinator(directory)) {
            pool.shutdown();
            assertThrows(RejectedExecutionException.class, () -> apply.start(pool));
            var result = apply.query(GROUP, () -> fail("rejected worker ran"), Long.MAX_VALUE);
            RuntimeFailure failure = assertInstanceOf(RuntimeFailure.class,
                    assertThrows(ExecutionException.class,
                            () -> result.get(2, TimeUnit.SECONDS)).getCause());
            assertEquals(RuntimeFailure.Reason.SERVER_STOPPED, failure.reason());
        }
    }

    @Test
    void runtimeGroupRegistrationRecoversBeforeAdmissionAndStaysBounded(@TempDir Path directory)
            throws Exception {
        GroupId added = new GroupId("added");
        GroupId excess = new GroupId("excess");
        NodeId local = new NodeId("node");
        var initial = new FileLogStorage(directory, local, GROUP);
        var newLog = new FileLogStorage(directory, local, added);
        try (var pool = Executors.newSingleThreadExecutor();
             var apply = new ApplyCoordinator(Map.of(GROUP, initial),
                     Map.of(GROUP, entry -> { }), 1, 4, 1, 2)) {
            apply.start(pool);
            apply.register(added, newLog, entry -> { });
            assertThrows(ExecutionException.class,
                    () -> apply.query(added, () -> 1, Long.MAX_VALUE).get(2, TimeUnit.SECONDS));
            assertNotNull(apply.recoveryApplier(added));
            apply.restore(added, 0);
            assertEquals(7, apply.query(added, () -> 7, Long.MAX_VALUE)
                    .get(2, TimeUnit.SECONDS));
            assertThrows(IllegalStateException.class,
                    () -> apply.register(excess,
                            new FileLogStorage(directory, local, excess), entry -> { }));
            apply.unregister(added);
            assertThrows(ExecutionException.class,
                    () -> apply.query(added, () -> 1, Long.MAX_VALUE).get(2, TimeUnit.SECONDS));
        }
    }

    @Test
    void retirementWaitsForRunningStateWorkAndCannotBeCancelledByCaller(@TempDir Path directory)
            throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try (var pool = Executors.newSingleThreadExecutor();
             var apply = coordinator(directory)) {
            apply.start(pool);
            try {
                var running = apply.query(GROUP, () -> {
                    entered.countDown();
                    release.await();
                    return 1;
                }, Long.MAX_VALUE);
                assertTrue(entered.await(2, TimeUnit.SECONDS));
                var retirement = apply.unregisterAndDrain(GROUP);
                assertFalse(retirement.toCompletableFuture().isDone(),
                        "removal must not close logs while State still uses them");
                retirement.toCompletableFuture().cancel(false);
                assertFalse(retirement.toCompletableFuture().isDone(),
                        "a caller cannot cancel the authoritative retirement barrier");
                release.countDown();
                running.get(2, TimeUnit.SECONDS);
                retirement.toCompletableFuture().get(2, TimeUnit.SECONDS);
            } finally {
                release.countDown();
            }
        }
    }

    @Test
    void repeatedIdlePublicationAndShutdownWakeTheStateOwner(@TempDir Path directory)
            throws Exception {
        try (var pool = Executors.newSingleThreadExecutor();
             var apply = coordinator(directory)) {
            apply.start(pool);
            for (int i = 0; i < 100; i++) {
                int expected = i;
                assertEquals(expected, apply.query(GROUP, () -> expected, Long.MAX_VALUE)
                        .get(2, TimeUnit.SECONDS));
            }
            apply.unregisterAndDrain(GROUP).toCompletableFuture().get(2, TimeUnit.SECONDS);
        }
    }

    private ApplyCoordinator coordinator(Path directory) {
        var log = new FileLogStorage(directory, new NodeId("node"), GROUP);
        return new ApplyCoordinator(Map.of(GROUP, log), Map.of(GROUP, entry -> { }),
                1, 4, 1);
    }
}

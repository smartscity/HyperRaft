package io.hyperraft.runtime.replica;

import static org.junit.jupiter.api.Assertions.*;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.runtime.config.AppendSettings;
import io.hyperraft.runtime.failure.RuntimeFailure;
import io.hyperraft.storage.election.ElectionMetadata;
import io.hyperraft.storage.election.FileElectionMetadataStorage;
import io.hyperraft.storage.log.FileLogStorage;
import io.hyperraft.storage.log.LogStorage;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/**
 * Proves disk progress is autonomous, bounded and ordered independently of callbacks.
 */
@Timeout(15)
class AutonomousStorageConsumptionTest {
    @Test
    void idleWorkerStartsAfterOwnerBatchAndStillConsumesWithoutCollection(@TempDir Path root) {
        var sizes = new ArrayList<Integer>();
        var fixture = fixture(root, settings(4, 4, 49152), batch -> sizes.add(batch.size()));
        var executor = new ManualExecutor();
        fixture.storage.start(executor);
        fixture.storage.beginTurn();
        var first = append(fixture.storage, 1, 1);
        var second = append(fixture.storage, 2, 1);
        assertTrue(executor.tasks.isEmpty(), "idle consumption waits only for this owner turn");
        fixture.storage.finishTurn();
        assertEquals(1, executor.tasks.size());
        executor.next();
        assertEquals(List.of(2), sizes);
        assertEquals(2, fixture.log.lastIndex());
        assertFalse(first.isDone());
        assertFalse(second.isDone());
        assertTrue(fixture.storage.completeBatch(1, Long.MAX_VALUE));
        assertTrue(first.isDone());
        assertFalse(second.isDone());
        assertTrue(fixture.storage.completeBatch(4, Long.MAX_VALUE));
        assertTrue(second.isDone());
    }

    @Test
    void expiredCompletionBudgetRetainsFollowingReadyReceiptWithoutRepeatingIo(@TempDir Path root) {
        var sizes = new ArrayList<Integer>();
        var fixture = fixture(root, settings(4, 4, 49152), batch -> sizes.add(batch.size()));
        var executor = new ManualExecutor();
        fixture.storage.start(executor);
        var first = append(fixture.storage, 1, 1);
        var second = append(fixture.storage, 2, 1);
        executor.next();
        assertEquals(2, fixture.log.lastIndex());
        assertEquals(List.of(2), sizes);
        assertTrue(fixture.storage.completeBatch(8, System.nanoTime() - 1));
        assertTrue(first.isDone(), "first opportunity remains available despite the expired deadline");
        assertFalse(second.isDone(), "the following ready receipt belongs to a later owner opportunity");
        assertTrue(executor.tasks.isEmpty(), "both writes already finished on the shared worker");
        assertTrue(fixture.storage.completeBatch(8, Long.MAX_VALUE));
        assertTrue(second.isDone());
        assertEquals(List.of(2), sizes, "collecting the later receipt never repeats storage work");
    }

    @Test
    void commitStartsIdleConsumerBeforeOwnerTurnEndsAndPreservesOrder(@TempDir Path root) {
        var order = new ArrayList<String>();
        var fixture = fixture(root, settings(4, 4, 49152),
                batch -> order.add("append-" + batch.getFirst().index()));
        var executor = new ManualExecutor();
        fixture.storage.start(executor);
        fixture.storage.beginTurn();
        var first = append(fixture.storage, 1, 1);
        assertTrue(executor.tasks.isEmpty());
        var notified = new AtomicInteger();
        fixture.storage.submitCommit(() -> {
            order.add("commit-1");
            fixture.log.commit(1);
        }, notified::incrementAndGet, error -> fail(error));
        assertEquals(1, executor.tasks.size(), "commit must not wait for finishTurn");
        var second = append(fixture.storage, 2, 1);
        assertEquals(1, executor.tasks.size(), "the active consumer owns subsequent appends");
        executor.next();
        assertEquals(List.of("append-1", "commit-1", "append-2"), order);
        assertEquals(1, fixture.log.commitIndex());
        assertEquals(0, notified.get(), "I/O must not run protocol callbacks");
        assertFalse(first.isDone());
        assertFalse(second.isDone());
        fixture.storage.finishTurn();
        assertTrue(executor.tasks.isEmpty(), "ending the turn must not start a duplicate consumer");
        assertTrue(fixture.storage.completeBatch(4, Long.MAX_VALUE));
        assertTrue(first.isDone());
        assertTrue(second.isDone());
        assertEquals(1, notified.get());
    }

    @Test
    void rejectedImmediateCommitRetainsDeferredAppendForOwnerFailure(@TempDir Path root) {
        var fixture = fixture(root, settings(4, 4, 49152), batch -> {});
        var executor = new ManualExecutor();
        fixture.storage.start(executor);
        fixture.storage.beginTurn();
        var first = append(fixture.storage, 1, 1);
        var rejected = new AtomicInteger();
        executor.shutdown();
        assertThrows(RejectedExecutionException.class, () -> fixture.storage.submitCommit(
                () -> fixture.log.commit(1), () -> fail("rejected commit succeeded"),
                error -> rejected.incrementAndGet()));
        assertEquals(1, rejected.get());
        fixture.storage.abortTurn();
        fixture.storage.stop(new IllegalStateException("owner failed"));
        assertTrue(first.isCompletedExceptionally());
        assertEquals(0, fixture.log.lastIndex());
        assertEquals(0, fixture.log.commitIndex());
    }

    @Test
    void rejectedDeferredWorkerRetainsFailureOwnership(@TempDir Path root) {
        var fixture = fixture(root, settings(4, 4, 49152), batch -> {});
        var executor = new ManualExecutor();
        fixture.storage.start(executor);
        fixture.storage.beginTurn();
        var first = append(fixture.storage, 1, 1);
        var second = append(fixture.storage, 2, 1);
        executor.shutdown();
        assertThrows(RejectedExecutionException.class, fixture.storage::finishTurn);
        assertThrows(CompletionException.class, fixture.storage.pendingCompletion()::join);
        fixture.storage.stop(new IllegalStateException("owner failed"));
        assertTrue(first.isCompletedExceptionally());
        assertTrue(second.isCompletedExceptionally());
        assertEquals(0, fixture.log.lastIndex());
    }

    @Test
    void exclusiveWorkIsNotHeldByOwnerBatch(@TempDir Path root) {
        var fixture = fixture(root, settings(4, 4, 49152), batch -> {});
        var executor = new ManualExecutor();
        fixture.storage.start(executor);
        fixture.storage.beginTurn();
        fixture.storage.submit(() -> {}, () -> {}, error -> fail(error));
        assertEquals(1, executor.tasks.size());
        fixture.storage.finishTurn();
        executor.next();
        assertTrue(fixture.storage.complete());
    }

    @Test
    void consumesAndCoalescesMultipleBatchesWithoutAnyOwnerCollection(@TempDir Path root) {
        var sizes = new ArrayList<Integer>();
        var fixture = fixture(root, settings(4, 2, 49152), batch -> sizes.add(batch.size()));
        var executor = new ManualExecutor();
        fixture.storage.start(executor);
        var receipts = new ArrayList<CompletableFuture<Void>>();
        for (int i = 1; i <= 4; i++) {
            receipts.add(append(fixture.storage, i, 1));
        }
        assertEquals(0, fixture.log.lastIndex());
        executor.next();
        assertEquals(4, fixture.log.lastIndex(), "both physical batches must finish without owner steps");
        assertEquals(List.of(2, 2), sizes, "disk consumer coalesces separate admission batches");
        assertEquals(0, fixture.log.commitIndex(), "durability is not commit or client success");
        assertTrue(receipts.stream().noneMatch(CompletableFuture::isDone));
        assertFalse(fixture.storage.appendCapacity().available(), "uncollected receipts retain credits");
        assertTrue(fixture.storage.busy(), "control transitions still wait for protocol collection");
        for (int i = 0; i < 4; i++) {
            assertTrue(fixture.storage.complete());
        }
        assertTrue(receipts.stream().allMatch(CompletableFuture::isDone));
        assertFalse(fixture.storage.busy());
        assertEquals(4, fixture.storage.appendCapacity().entries());
    }

    @Test
    void commitOccupiesItsOrderedPositionWithoutWaitingForAppendQueueToEmpty(@TempDir Path root) {
        var order = new ArrayList<String>();
        var fixture = fixture(root, settings(4, 4, 49152), batch -> order.add("append-" + batch.getFirst().index()));
        var executor = new ManualExecutor();
        fixture.storage.start(executor);
        append(fixture.storage, 1, 1);
        var notifications = new AtomicInteger();
        assertTrue(fixture.storage.canSubmitCommit());
        fixture.storage.submitCommit(() -> {
            order.add("commit-1");
            fixture.log.commit(1);
        }, notifications::incrementAndGet, error -> fail(error));
        append(fixture.storage, 2, 1);
        assertFalse(fixture.storage.canSubmitCommit());
        assertThrows(IllegalStateException.class, () -> fixture.storage.submit(
                () -> fixture.log.truncateSuffix(0), () -> {}, error -> {}));
        executor.next();
        assertEquals(List.of("append-1", "commit-1", "append-2"), order);
        assertEquals(2, fixture.log.lastIndex());
        assertEquals(1, fixture.log.commitIndex());
        assertEquals(0, notifications.get());
        assertTrue(fixture.storage.canSubmitCommit(), "physical completion frees commit execution, not receipt credits");
        fixture.storage.complete();
        fixture.storage.complete();
        assertEquals(1, notifications.get());
        assertTrue(fixture.storage.canSubmitCommit());
    }

    @Test
    void byteCreditsCoverQueuedRunningAndUncollectedWork(@TempDir Path root) {
        var fixture = fixture(root, settings(4, 4, 32801), batch -> {});
        var executor = new ManualExecutor();
        fixture.storage.start(executor);
        var first = append(fixture.storage, 1, 32768);
        assertEquals(0, fixture.storage.appendCapacity().bytes());
        assertThrows(RuntimeFailure.class, () -> append(fixture.storage, 2, 1));
        executor.next();
        assertEquals(0, fixture.storage.appendCapacity().bytes());
        assertFalse(first.isDone());
        fixture.storage.complete();
        assertEquals(32801, fixture.storage.appendCapacity().bytes());
        assertTrue(first.isDone());
    }

    @Test
    void completedCommitsAdvanceWithoutCollectionUntilIndependentReceiptLimit(@TempDir Path root) {
        var fixture = fixture(root, settings(4, 4, 49152), batch -> {});
        for (int index = 1; index <= CommitProgress.CAPACITY + 1; index++) {
            fixture.log.append(new LogEntry(index, 1, new byte[1]));
        }
        var executor = new ManualExecutor();
        fixture.storage.start(executor);
        var callbacks = new ArrayList<Integer>();
        for (int index = 1; index <= CommitProgress.CAPACITY; index++) {
            int captured = index;
            assertTrue(fixture.storage.canSubmitCommit());
            fixture.storage.submitCommit(index, 1, TIMELINE,
                    () -> callbacks.add(captured), error -> fail(error));
            assertFalse(fixture.storage.canSubmitCommit(), "at most one unfinished physical commit");
            executor.next();
            assertEquals(index, fixture.log.commitIndex());
            assertTrue(callbacks.isEmpty(), "storage never executes protocol continuations");
        }
        assertFalse(fixture.storage.canSubmitCommit(), "completed receipts still consume commit credits");
        assertTrue(fixture.storage.busy(), "exclusive transitions still require collection");
        assertEquals(4, fixture.storage.appendCapacity().entries(), "commit credits do not consume append credits");
        assertThrows(IllegalStateException.class, () -> fixture.storage.submit(
                () -> fail("exclusive transition crossed retained commits"), () -> {}, ignored -> {}));
        var rejected = new AtomicInteger();
        RuntimeFailure failure = assertThrows(RuntimeFailure.class, () -> fixture.storage.submitCommit(
                CommitProgress.CAPACITY + 1, 1, TIMELINE, () -> fail("rejected commit succeeded"),
                ignored -> rejected.incrementAndGet()));
        assertEquals(RuntimeFailure.Reason.BACKPRESSURE, failure.reason());
        assertEquals(1, rejected.get());
        assertTrue(fixture.storage.complete());
        assertEquals(List.of(1), callbacks);
        fixture.storage.submitCommit(CommitProgress.CAPACITY + 1, 1, TIMELINE,
                () -> callbacks.add(CommitProgress.CAPACITY + 1), error -> fail(error));
        for (int index = 2; index <= CommitProgress.CAPACITY; index++) {
            assertTrue(fixture.storage.complete());
            assertFalse(fixture.storage.canSubmitCommit(), "old receipt cannot clear the newest in-flight identity");
        }
        executor.next();
        assertTrue(fixture.storage.canSubmitCommit());
        assertTrue(fixture.storage.complete());
        assertEquals(java.util.stream.IntStream.rangeClosed(1, CommitProgress.CAPACITY + 1).boxed().toList(), callbacks);
        assertFalse(fixture.storage.busy());
        fixture.storage.submit(() -> {}, () -> {}, error -> fail(error));
        executor.next();
        assertTrue(fixture.storage.complete(), "exclusive work is admitted after the FIFO fully drains");
    }

    @Test
    void stopRejectsCompletedAndQueuedCommitCallbacksWithoutLateSuccess(@TempDir Path root) {
        var fixture = fixture(root, settings(4, 4, 49152), batch -> {});
        fixture.log.append(List.of(new LogEntry(1, 1, new byte[1]), new LogEntry(2, 1, new byte[1])));
        var executor = new ManualExecutor();
        fixture.storage.start(executor);
        var failed = new AtomicInteger();
        fixture.storage.submitCommit(1, 1, TIMELINE, () -> fail("stopped commit callback ran"),
                ignored -> failed.incrementAndGet());
        executor.next();
        fixture.storage.submitCommit(2, 1, TIMELINE, () -> fail("stopped commit callback ran"),
                ignored -> failed.incrementAndGet());
        var pending = fixture.storage.pendingCompletion();
        fixture.storage.stop(new IllegalStateException("term lifetime ended"));
        assertEquals(2, failed.get());
        assertThrows(CompletionException.class, pending::join);
        executor.next();
        assertEquals(1, fixture.log.commitIndex());
        assertFalse(fixture.storage.canSubmitCommit());
        assertFalse(fixture.storage.complete());
    }

    @Test
    void failedLaterCommitRetainsEarlierSuccessAndRejectsFollowingAppend(@TempDir Path root) {
        var fixture = fixture(root, settings(4, 4, 49152), batch -> {});
        fixture.log.append(new LogEntry(1, 1, new byte[1]));
        var executor = new ManualExecutor();
        fixture.storage.start(executor);
        var success = new AtomicInteger();
        var failure = new AtomicInteger();
        fixture.storage.submitCommit(1, 1, TIMELINE, success::incrementAndGet, error -> fail(error));
        executor.next();
        fixture.storage.submitCommit(() -> { throw new IllegalStateException("commit force failed"); },
                () -> fail("failed commit succeeded"), ignored -> failure.incrementAndGet());
        var following = append(fixture.storage, 2, 1);
        executor.next();
        assertFalse(fixture.storage.canSubmitCommit());
        assertEquals(1, fixture.log.lastIndex());
        assertTrue(fixture.storage.complete());
        assertEquals(1, success.get());
        assertThrows(CompletionException.class, fixture.storage::complete);
        assertEquals(1, failure.get());
        fixture.storage.stop(new IllegalStateException("fatal persistence error"));
        assertTrue(following.isCompletedExceptionally());
    }

    @Test
    void rejectedNewCommitPreservesOlderUncollectedIdentity(@TempDir Path root) {
        var fixture = fixture(root, settings(4, 4, 49152), batch -> {});
        fixture.log.append(List.of(new LogEntry(1, 1, new byte[1]), new LogEntry(2, 1, new byte[1])));
        var executor = new ManualExecutor();
        fixture.storage.start(executor);
        var success = new AtomicInteger();
        var failure = new AtomicInteger();
        fixture.storage.submitCommit(1, 1, TIMELINE, success::incrementAndGet, error -> fail(error));
        executor.next();
        executor.shutdown();
        assertThrows(RejectedExecutionException.class, () -> fixture.storage.submitCommit(
                2, 1, TIMELINE, () -> fail("rejected commit succeeded"), ignored -> failure.incrementAndGet()));
        assertEquals(1, failure.get());
        assertTrue(fixture.storage.complete());
        assertEquals(1, success.get());
        assertEquals(1, fixture.log.commitIndex());
        assertFalse(fixture.storage.busy());
    }

    @Test
    void typedCommitRejectsUnpersistedAndWrongTermTargets(@TempDir Path root) {
        var fixture = fixture(root, settings(4, 4, 49152), batch -> {});
        fixture.log.append(new LogEntry(1, 1, new byte[1]));
        assertThrows(IllegalArgumentException.class, () -> new StorageWrite.Commit(fixture.log, 0, 1, TIMELINE));
        assertThrows(IllegalArgumentException.class, () -> new StorageWrite.Commit(fixture.log, 1, 0, TIMELINE));
        assertThrows(IllegalStateException.class, () -> new StorageWrite.Commit(fixture.log, 2, 1, TIMELINE).execute());
        assertThrows(IllegalStateException.class, () -> new StorageWrite.Commit(fixture.log, 1, 2, TIMELINE).execute());
        assertEquals(0, fixture.log.commitIndex());
        new StorageWrite.Commit(fixture.log, 1, 1, TIMELINE).execute();
        assertEquals(1, fixture.log.commitIndex());
    }

    @Test
    void diskFailureStopsLaterCommandsAndRetainsTerminalReceipts(@TempDir Path root) {
        var fixture = fixture(root, settings(4, 1, 49152), batch -> {
            if (batch.getFirst().index() == 2) {
                throw new IllegalStateException("injected second force failure");
            }
        });
        var executor = new ManualExecutor();
        fixture.storage.start(executor);
        var first = append(fixture.storage, 1, 1);
        var second = append(fixture.storage, 2, 1);
        var third = append(fixture.storage, 3, 1);
        var io = fixture.storage.pendingCompletion();
        executor.next();
        assertThrows(CompletionException.class, io::join);
        assertEquals(1, fixture.log.lastIndex());
        assertFalse(fixture.storage.appendCapacity().available());
        assertTrue(fixture.storage.complete());
        assertTrue(first.isDone());
        assertThrows(CompletionException.class, fixture.storage::complete);
        assertTrue(second.isCompletedExceptionally());
        fixture.storage.stop(new IllegalStateException("replica failed"));
        assertTrue(third.isCompletedExceptionally());
    }

    @Test
    void stopBeforeWorkerStartsRejectsAllWorkWithoutWriting(@TempDir Path root) {
        var fixture = fixture(root, settings(4, 1, 49152), batch -> {});
        var executor = new ManualExecutor();
        fixture.storage.start(executor);
        var first = append(fixture.storage, 1, 1);
        var second = append(fixture.storage, 2, 1);
        var io = fixture.storage.pendingCompletion();
        fixture.storage.stop(new IllegalStateException("shutdown"));
        assertTrue(first.isCompletedExceptionally());
        assertTrue(second.isCompletedExceptionally());
        assertTrue(io.isDone());
        executor.next();
        assertEquals(0, fixture.log.lastIndex());
        assertFalse(fixture.storage.complete());
    }

    @Test
    void stopDuringIoWaitsForActiveWriteAndNeverStartsLaterBatch(@TempDir Path root) throws Exception {
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var fixture = fixture(root, settings(4, 1, 49152), batch -> {
            entered.countDown();
            try {
                assertTrue(release.await(5, TimeUnit.SECONDS));
            } catch (InterruptedException error) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(error);
            }
        });
        try (var executor = Executors.newSingleThreadExecutor()) {
            fixture.storage.start(executor);
            var first = append(fixture.storage, 1, 1);
            try {
                assertTrue(entered.await(5, TimeUnit.SECONDS));
                var second = append(fixture.storage, 2, 1);
                var io = fixture.storage.pendingCompletion();
                fixture.storage.stop(new IllegalStateException("shutdown"));
                assertFalse(io.isDone(), "shutdown must not close the log during active I/O");
                assertTrue(first.isCompletedExceptionally());
                assertTrue(second.isCompletedExceptionally());
                release.countDown();
                assertThrows(java.util.concurrent.ExecutionException.class, () -> io.get(5, TimeUnit.SECONDS));
                assertEquals(1, fixture.log.lastIndex());
                assertFalse(fixture.storage.complete());
                assertTrue(first.isCompletedExceptionally());
            } finally {
                release.countDown();
            }
        }
    }

    @Test
    void busyGroupYieldsSharedWorkerBeforeContinuingItsBacklog(@TempDir Path root) {
        var fixture = fixture(root, settings(12, 1, 49152), batch -> {});
        var executor = new ManualExecutor();
        fixture.storage.start(executor);
        for (int i = 1; i <= 10; i++) {
            append(fixture.storage, i, 1);
        }
        var cold = new AtomicInteger();
        executor.execute(cold::incrementAndGet);
        executor.next();
        assertEquals(8, fixture.log.lastIndex(), "one shared-worker turn has a finite quantum");
        executor.next();
        assertEquals(1, cold.get(), "unrelated shared work runs before the hot Group resumes");
        executor.next();
        assertEquals(10, fixture.log.lastIndex());
    }

    @Test
    void rejectedRescheduleTerminatesEveryAcceptedRemainder(@TempDir Path root) {
        var fixture = fixture(root, settings(12, 1, 49152), batch -> {});
        var executor = new ManualExecutor();
        fixture.storage.start(executor);
        var receipts = new ArrayList<CompletableFuture<Void>>();
        for (int i = 1; i <= 10; i++) {
            receipts.add(append(fixture.storage, i, 1));
        }
        var io = fixture.storage.pendingCompletion();
        executor.stopped = true;
        executor.next();
        assertThrows(CompletionException.class, io::join);
        assertEquals(8, fixture.log.lastIndex());
        for (int i = 0; i < 8; i++) {
            fixture.storage.complete();
        }
        assertThrows(CompletionException.class, fixture.storage::complete);
        fixture.storage.stop(new IllegalStateException("executor rejected"));
        assertTrue(receipts.get(8).isCompletedExceptionally());
        assertTrue(receipts.get(9).isCompletedExceptionally());
    }

    private static CompletableFuture<Void> append(ReplicaStorage storage, long index, int bytes) {
        var receipt = new CompletableFuture<Void>();
        storage.submitAppend(List.of(new LogEntry(index, 1, new byte[bytes])), TIMELINE,
                () -> receipt.complete(null), receipt::completeExceptionally, () -> {});
        return receipt;
    }

    private static final ReplicaWriteTimeline TIMELINE = new ReplicaWriteTimeline("node", "group");

    private static AppendSettings settings(int capacity, int maxEntries, long bytes) {
        return new AppendSettings(capacity, bytes, maxEntries, 49152, Duration.ZERO);
    }

    private record Fixture(ReplicaStorage storage, FileLogStorage log) {}

    @SuppressWarnings("unchecked")
    private static Fixture fixture(Path root, AppendSettings settings, Consumer<List<LogEntry>> before) {
        var node = new NodeId("node");
        var group = new GroupId("group");
        var log = new FileLogStorage(root, node, group);
        LogStorage observed = (LogStorage) Proxy.newProxyInstance(LogStorage.class.getClassLoader(),
                new Class<?>[] {LogStorage.class}, (proxy, method, args) -> {
                    if (method.getName().equals("append") && args[0] instanceof List<?>) {
                        before.accept((List<LogEntry>) args[0]);
                    }
                    try {
                        return method.invoke(log, args);
                    } catch (InvocationTargetException failure) {
                        throw failure.getCause();
                    }
                });
        var storage = new ReplicaStorage(new FileElectionMetadataStorage(root, node, group),
                observed, () -> {}, new ElectionMetadata(0, null));
        storage.configureAppends(settings);
        return new Fixture(storage, log);
    }

    private static final class ManualExecutor extends AbstractExecutorService {
        private final ArrayDeque<Runnable> tasks = new ArrayDeque<>();
        private boolean stopped;

        @Override
        public void execute(Runnable command) {
            if (stopped) {
                throw new RejectedExecutionException();
            }
            tasks.addLast(command);
        }

        void next() {
            tasks.removeFirst().run();
        }

        @Override
        public void shutdown() {
            stopped = true;
        }

        @Override
        public List<Runnable> shutdownNow() {
            stopped = true;
            var remaining = List.copyOf(tasks);
            tasks.clear();
            return remaining;
        }

        @Override
        public boolean isShutdown() {
            return stopped;
        }

        @Override
        public boolean isTerminated() {
            return stopped && tasks.isEmpty();
        }

        @Override
        public boolean awaitTermination(long timeout, TimeUnit unit) {
            return isTerminated();
        }
    }
}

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
import io.hyperraft.storage.log.LogIoObserver;
import io.hyperraft.storage.log.LogStorage;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import jdk.jfr.Recording;
import jdk.jfr.consumer.RecordingFile;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/**
 * Verifies bounded commit composition against real forced storage and owner receipts.
 */
@Timeout(20)
class CommitPublicationTest {
    private static final ReplicaWriteTimeline TIMELINE = new ReplicaWriteTimeline("commit-node", "commit-group");
    private static final NodeId NODE = new NodeId("commit-node");
    private static final GroupId GROUP = new GroupId("commit-group");

    @Test
    void typedTargetsQueueWithinOneForceAndKeepFifoCallbacks(@TempDir Path root) {
        try (var fixture = new Fixture(root, 3)) {
            var completed = new ArrayList<Integer>();
            fixture.commit(2, () -> completed.add(2));
            assertFalse(fixture.storage.canSubmitCommit(), "legacy opaque gate still waits for physical completion");
            assertTrue(fixture.storage.canSubmitCommit(3, 1), "new typed target need not wait for old I/O");
            fixture.commit(3, () -> completed.add(3));
            fixture.executor.next();
            assertEquals(3, fixture.log.commitIndex());
            assertEquals(List.of(LogIoObserver.ForceTarget.METADATA), fixture.forces);
            assertTrue(completed.isEmpty(), "the worker cannot run protocol callbacks");
            assertTrue(fixture.storage.complete());
            assertEquals(List.of(2), completed);
            assertTrue(fixture.storage.complete());
            assertEquals(List.of(2, 3), completed);
            assertFalse(fixture.storage.complete());
        }
    }

    @Test
    void realApplyCanObserveCombinedMaximumBeforeTheLastOwnerCallback(@TempDir Path root) throws Exception {
        try (var fixture = new Fixture(root, 3); var stateWorker = Executors.newSingleThreadExecutor()) {
            var executed = new ArrayList<Long>();
            var businessApplied = new CountDownLatch(3);
            try (var apply = new io.hyperraft.runtime.state.ApplyCoordinator(
                    java.util.Map.of(GROUP, fixture.log), java.util.Map.of(GROUP, entry -> {
                        executed.add(entry.index());
                        businessApplied.countDown();
                    }), 1)) {
                apply.restore(GROUP, 0);
                apply.start(stateWorker);
                var callbacks = new ArrayList<Integer>();
                fixture.commit(2, () -> {
                    callbacks.add(2);
                    apply.request(GROUP);
                });
                fixture.commit(3, () -> callbacks.add(3));
                fixture.executor.next();
                assertEquals(3, fixture.log.commitIndex());
                assertTrue(fixture.storage.complete(), "only the first original receipt is collected");
                assertTrue(businessApplied.await(5, TimeUnit.SECONDS));
                long applied = apply.query(GROUP, () -> apply.view(GROUP).appliedIndex(),
                        System.nanoTime() + TimeUnit.SECONDS.toNanos(5)).get(5, TimeUnit.SECONDS);
                assertEquals(3, applied);
                assertEquals(List.of(1L, 2L, 3L), executed);
                assertEquals(List.of(2), callbacks,
                        "the last callback is an owner observation, not a prerequisite for already durable Apply");
                assertTrue(fixture.storage.complete());
                assertEquals(List.of(2, 3), callbacks);
            }
        }
    }

    @Test
    void commitsThenAppendShareOneDataAndMetadataForceAndRetainMarkers(@TempDir Path root) throws Exception {
        try (var fixture = new Fixture(root, 3); var recording = new Recording()) {
            recording.enable("io.hyperraft.WriteStage");
            recording.start();
            var order = new ArrayList<String>();
            fixture.commit(2, () -> order.add("c2"));
            fixture.commit(3, () -> order.add("c3"));
            fixture.append(4, () -> order.add("a4"));
            fixture.append(5, () -> order.add("a5"));
            fixture.executor.next();
            assertEquals(List.of(LogIoObserver.ForceTarget.DATA, LogIoObserver.ForceTarget.METADATA), fixture.forces);
            assertEquals(5, fixture.log.lastIndex());
            assertEquals(3, fixture.log.commitIndex());
            assertEquals(0, fixture.truncations.get(), "append-only composition must not truncate a suffix");
            assertTrue(order.isEmpty());
            assertTrue(fixture.storage.completeBatch(32, Long.MAX_VALUE));
            assertEquals(List.of("c2", "c3", "a4", "a5"), order);
            recording.stop();
            Path file = root.resolve("commit-markers.jfr");
            recording.dump(file);
            var stages = RecordingFile.readAllEvents(file).stream()
                    .filter(event -> event.getEventType().getName().equals("io.hyperraft.WriteStage"))
                    .filter(event -> event.getString("node").equals(TIMELINE.node())
                            && event.getString("group").equals(TIMELINE.group()))
                    .map(event -> event.getString("stage") + ":" + event.getLong("firstIndex")
                            + "-" + event.getLong("lastIndex")).toList();
            assertEquals(List.of("COMMIT_IO_BEGIN:2-2", "COMMIT_IO_BEGIN:3-3", "IO_BEGIN:4-5",
                    "DURABLE:4-5", "COMMIT_DURABLE:2-2", "COMMIT_DURABLE:3-3"), stages);
        }
        try (var recovered = new FileLogStorage(root, NODE, GROUP)) {
            assertEquals(5, recovered.lastIndex());
            assertEquals(3, recovered.commitIndex());
        }
    }

    @Test
    void appendBeforeCommitsKeepsTicketOrderAndUsesTheSamePublication(@TempDir Path root) {
        try (var fixture = new Fixture(root, 3)) {
            var order = new ArrayList<String>();
            fixture.append(4, () -> order.add("a4"));
            fixture.commit(2, () -> order.add("c2"));
            fixture.commit(3, () -> order.add("c3"));
            fixture.executor.next();
            assertEquals(List.of(LogIoObserver.ForceTarget.DATA, LogIoObserver.ForceTarget.METADATA), fixture.forces);
            fixture.storage.completeBatch(32, Long.MAX_VALUE);
            assertEquals(List.of("a4", "c2", "c3"), order);
        }
    }

    @Test
    void anIsolatedLastTargetFlushesWithoutAnyAppendOrOwnerWake(@TempDir Path root) {
        try (var fixture = new Fixture(root, 3)) {
            fixture.commit(3, () -> {});
            assertEquals(1, fixture.executor.tasks.size());
            fixture.executor.next();
            assertEquals(3, fixture.log.commitIndex());
            assertEquals(List.of(LogIoObserver.ForceTarget.METADATA), fixture.forces);
            assertTrue(fixture.executor.tasks.isEmpty());
        }
    }

    @Test
    void duplicatesRegressionsAndDifferentTermsConsumeNoReceipt(@TempDir Path root) {
        try (var fixture = new Fixture(root, 3)) {
            fixture.commit(2, () -> {});
            for (int repeat = 0; repeat < 40; repeat++) {
                assertFalse(fixture.storage.canSubmitCommit(2, 1));
                assertFalse(fixture.storage.canSubmitCommit(1, 1));
                assertFalse(fixture.storage.canSubmitCommit(3, 2));
            }
            var rejected = new AtomicInteger();
            assertThrows(IllegalStateException.class, () -> fixture.storage.submitCommit(
                    2, 1, TIMELINE, () -> fail("duplicate succeeded"), ignored -> rejected.incrementAndGet()));
            assertEquals(1, rejected.get());
            assertTrue(fixture.storage.canSubmitCommit(3, 1));
            fixture.commit(3, () -> {});
            fixture.executor.next();
            assertEquals(3, fixture.log.commitIndex());
        }
    }

    @Test
    void fullReceiptBoundPersistsUntilCollectionEvenAfterCombinedForce(@TempDir Path root) {
        try (var fixture = new Fixture(root, 34)) {
            for (int index = 1; index <= CommitProgress.CAPACITY; index++) {
                assertTrue(fixture.storage.canSubmitCommit(index, 1));
                fixture.commit(index, () -> {});
            }
            assertTrue(fixture.storage.canEvaluateCommit(), "capacity is not a lifecycle or exclusive barrier");
            assertFalse(fixture.storage.canSubmitCommit(33, 1));
            assertThrows(RuntimeFailure.class, () -> fixture.storage.submitCommit(
                    33, 1, TIMELINE, () -> fail("full queue succeeded"), ignored -> {}));
            fixture.executor.next();
            assertEquals(32, fixture.log.commitIndex());
            assertEquals(List.of(LogIoObserver.ForceTarget.METADATA), fixture.forces);
            assertFalse(fixture.storage.canSubmitCommit(33, 1));
            assertTrue(fixture.storage.complete());
            assertTrue(fixture.storage.canSubmitCommit(33, 1));
            fixture.commit(33, () -> {});
            for (int index = 2; index <= 32; index++) {
                assertTrue(fixture.storage.complete());
                assertFalse(fixture.storage.canSubmitCommit(), "old collection cannot free the newer opaque execution gate");
            }
            fixture.executor.next();
            assertEquals(33, fixture.log.commitIndex());
            assertTrue(fixture.storage.complete());
            assertFalse(fixture.storage.busy());
        }
    }

    @Test
    void opaqueCommitIsNeitherMergedNorCrossedByTypedTargets(@TempDir Path root) {
        try (var fixture = new Fixture(root, 3)) {
            fixture.storage.submitCommit(() -> fixture.log.commit(2), () -> {}, error -> fail(error));
            assertFalse(fixture.storage.canSubmitCommit(3, 1));
            fixture.executor.next();
            assertTrue(fixture.storage.canSubmitCommit(), "legacy gate keeps physical-completion semantics");
            assertFalse(fixture.storage.canSubmitCommit(3, 1), "typed work waits for an opaque receipt to be collected");
            fixture.storage.complete();
            assertTrue(fixture.storage.canSubmitCommit(3, 1));
            fixture.commit(3, () -> {});
            fixture.executor.next();
            assertEquals(List.of(LogIoObserver.ForceTarget.METADATA, LogIoObserver.ForceTarget.METADATA), fixture.forces);
        }
    }

    @Test
    void qualificationGateRejectsNewExclusiveFailedAndStoppedLifetimes(@TempDir Path root) {
        try (var log = new FileLogStorage(root, NODE, GROUP)) {
            var storage = storage(root, log);
            assertFalse(storage.canEvaluateCommit());
            var executor = new ManualExecutor();
            storage.start(executor);
            assertTrue(storage.canEvaluateCommit());
            storage.submit(() -> {}, () -> {}, error -> fail(error));
            assertFalse(storage.canEvaluateCommit());
            executor.next();
            assertFalse(storage.canEvaluateCommit(), "uncollected exclusive completion remains a barrier");
            storage.complete();
            assertTrue(storage.canEvaluateCommit());
            storage.submit(() -> { throw new IllegalStateException("injected force failure"); }, () -> {}, ignored -> {});
            executor.next();
            assertFalse(storage.canEvaluateCommit());
            storage.stop(new IllegalStateException("stop"));
            assertFalse(storage.canEvaluateCommit());
        }
    }

    @Test
    void laterTargetsCannotChangeAnExecutingCommit(@TempDir Path root) throws Exception {
        var gate = new ForceGate(LogIoObserver.ForceTarget.METADATA);
        try (var fixture = new Fixture(root, 3, gate); var worker = Executors.newSingleThreadExecutor()) {
            var first = new AtomicInteger();
            fixture.commit(1, first::incrementAndGet);
            gate.arm();
            var running = worker.submit(fixture.executor::next);
            try {
                assertTrue(gate.entered.await(5, TimeUnit.SECONDS));
                assertTrue(fixture.storage.canSubmitCommit(2, 1));
                fixture.commit(2, () -> {});
                fixture.commit(3, () -> {});
                assertEquals(0, fixture.log.commitIndex());
                assertEquals(0, first.get());
            } finally {
                gate.release.countDown();
            }
            running.get(5, TimeUnit.SECONDS);
            assertEquals(3, fixture.log.commitIndex());
            assertEquals(List.of(LogIoObserver.ForceTarget.METADATA, LogIoObserver.ForceTarget.METADATA), fixture.forces,
                    "later targets are a second physical publication, not an upgrade of the executing command");
            fixture.storage.completeBatch(32, Long.MAX_VALUE);
            assertEquals(1, first.get());
        }
    }

    @Test
    void stopRejectsEveryActiveCombinedReceiptExactlyOnce(@TempDir Path root) throws Exception {
        var gate = new ForceGate(LogIoObserver.ForceTarget.DATA);
        try (var fixture = new Fixture(root, 3, gate); var worker = Executors.newSingleThreadExecutor()) {
            var failed = new AtomicInteger();
            fixture.storage.submitCommit(2, 1, TIMELINE, () -> fail("late commit success"), ignored -> failed.incrementAndGet());
            fixture.storage.submitCommit(3, 1, TIMELINE, () -> fail("late commit success"), ignored -> failed.incrementAndGet());
            fixture.storage.submitAppend(List.of(entry(4)), TIMELINE, () -> fail("late append success"),
                    ignored -> failed.incrementAndGet(), () -> {});
            var pending = fixture.storage.pendingCompletion();
            gate.arm();
            var running = worker.submit(fixture.executor::next);
            try {
                assertTrue(gate.entered.await(5, TimeUnit.SECONDS));
                fixture.storage.stop(new IllegalStateException("stopped during data force"));
                assertEquals(3, failed.get());
                assertFalse(pending.isDone(), "executing I/O still owns its physical completion");
            } finally {
                gate.release.countDown();
            }
            running.get(5, TimeUnit.SECONDS);
            pending.get(5, TimeUnit.SECONDS);
            assertFalse(fixture.storage.complete());
            assertEquals(3, failed.get());
        }
    }

    @Test
    void combinedFailureRejectsAllOriginalAndQueuedReceipts(@TempDir Path root) {
        try (var fixture = new Fixture(root, 3)) {
            LogStorage failing = (LogStorage) Proxy.newProxyInstance(LogStorage.class.getClassLoader(),
                    new Class<?>[] {LogStorage.class}, (proxy, method, args) -> {
                        if (method.getName().equals("replaceSuffix")) {
                            throw new IllegalStateException("injected combined publication failure");
                        }
                        try {
                            return method.invoke(fixture.log, args);
                        } catch (InvocationTargetException failure) {
                            throw failure.getCause();
                        }
                    });
            var storage = storage(root, failing);
            storage.start(fixture.executor);
            int[] failures = new int[4];
            storage.submitCommit(2, 1, TIMELINE, () -> fail("success"), ignored -> failures[0]++);
            storage.submitCommit(3, 1, TIMELINE, () -> fail("success"), ignored -> failures[1]++);
            storage.submitAppend(List.of(entry(4)), TIMELINE, () -> fail("success"), ignored -> failures[2]++, () -> {});
            storage.submitAppend(List.of(new LogEntry(5, 2, new byte[1])), TIMELINE,
                    () -> fail("success"), ignored -> failures[3]++, () -> {});
            var pending = storage.pendingCompletion();
            fixture.executor.next();
            assertThrows(CompletionException.class, pending::join);
            assertFalse(storage.canEvaluateCommit());
            assertThrows(CompletionException.class, storage::complete);
            storage.stop(new IllegalStateException("failed"));
            assertArrayEquals(new int[] {1, 1, 1, 1}, failures);
            assertEquals(3, fixture.log.lastIndex());
            assertEquals(0, fixture.log.commitIndex());
        }
    }

    @Test
    void fusionRejectsSelfCommitDestructiveReplacementAndWrongTerm(@TempDir Path root) {
        try (var fixture = new Fixture(root, 3)) {
            var append = new StorageWrite.Append(fixture.log, TIMELINE, List.of(entry(4)));
            var settings = AppendSettings.defaults();
            assertNull(append.merge(new StorageWrite.Commit(fixture.log, 4, 1, TIMELINE), settings),
                    "new append cannot authorize its own commit");
            var destructive = new StorageWrite.AppendCommit(
                    new StorageWrite.Append(fixture.log, TIMELINE, List.of(entry(3))),
                    new StorageWrite.CommitBatch(List.of(new StorageWrite.Commit(fixture.log, 2, 1, TIMELINE))));
            assertThrows(IllegalStateException.class, destructive::execute);
            var wrongTerm = new StorageWrite.AppendCommit(
                    new StorageWrite.Append(fixture.log, TIMELINE, List.of(new LogEntry(4, 2, new byte[1]))),
                    new StorageWrite.CommitBatch(List.of(new StorageWrite.Commit(fixture.log, 2, 2, TIMELINE))));
            assertThrows(IllegalStateException.class, wrongTerm::execute);
            assertThrows(IllegalStateException.class,
                    () -> new StorageWrite.Commit(fixture.log, 4, 1, TIMELINE).execute());
            assertTrue(fixture.forces.isEmpty());
            assertEquals(3, fixture.log.lastIndex());
            assertEquals(0, fixture.log.commitIndex());
        }
    }

    @Test
    void fusionRetainsAppendBoundsStorageIdentityAndTermBoundaries(@TempDir Path root) {
        try (var fixture = new Fixture(root, 3); var other = new FileLogStorage(root.resolve("other"), NODE, GROUP)) {
            var commit = new StorageWrite.Commit(fixture.log, 3, 1, TIMELINE);
            var append = new StorageWrite.Append(fixture.log, TIMELINE, List.of(entry(4)));
            var bounded = new AppendSettings(4, 49152, 1, 49152, Duration.ZERO);
            StorageWrite combined = commit.merge(append, bounded);
            assertInstanceOf(StorageWrite.AppendCommit.class, combined);
            assertNull(combined.merge(new StorageWrite.Append(fixture.log, TIMELINE, List.of(entry(5))), bounded));
            assertNull(commit.merge(new StorageWrite.Append(other, TIMELINE, List.of(entry(4))), bounded));
            assertNull(commit.merge(new StorageWrite.Append(fixture.log,
                    new ReplicaWriteTimeline("other", "g"), List.of(entry(4))), bounded));
            assertNull(commit.merge(new StorageWrite.Append(fixture.log, TIMELINE,
                    List.of(new LogEntry(4, 2, new byte[1]))), bounded));
            assertNull(commit.merge(new StorageWrite.Action(() -> {}), bounded));
            assertNull(new StorageWrite.Action(() -> {}).merge(commit, bounded));
        }
    }

    private static LogEntry entry(long index) {
        return new LogEntry(index, 1, new byte[] {(byte) index});
    }

    private static ReplicaStorage storage(Path root, LogStorage log) {
        return new ReplicaStorage(new FileElectionMetadataStorage(root, NODE, GROUP), log,
                () -> {}, new ElectionMetadata(0, null));
    }

    private static final class Fixture implements AutoCloseable {
        private final List<LogIoObserver.ForceTarget> forces = new ArrayList<>();
        private final AtomicInteger truncations = new AtomicInteger();
        private final ManualExecutor executor = new ManualExecutor();
        private final FileLogStorage log;
        private final ReplicaStorage storage;

        Fixture(Path root, int entries) {
            this(root, entries, null);
        }

        Fixture(Path root, int entries, ForceGate gate) {
            log = new FileLogStorage(root, NODE, GROUP, FileLogStorage.DEFAULT_SEGMENT_BYTES, new LogIoObserver() {
                @Override
                public void forced(ForceTarget target, long durationNanos) {
                    forces.add(target);
                    if (gate != null) {
                        gate.forced(target);
                    }
                }

                @Override
                public void truncated(long bytes) {
                    truncations.incrementAndGet();
                }
            });
            for (int index = 1; index <= entries; index++) {
                log.append(entry(index));
            }
            forces.clear();
            truncations.set(0);
            storage = storage(root, log);
            storage.start(executor);
        }

        void commit(long index, Runnable after) {
            storage.submitCommit(index, 1, TIMELINE, after, error -> fail(error));
        }

        void append(long index, Runnable after) {
            storage.submitAppend(List.of(entry(index)), TIMELINE, after, error -> fail(error), () -> {});
        }

        @Override
        public void close() {
            storage.completeBatch(32, Long.MAX_VALUE);
            storage.stop(new IllegalStateException("test stopped"));
            log.close();
        }
    }

    private static final class ForceGate {
        private final LogIoObserver.ForceTarget target;
        private final CountDownLatch entered = new CountDownLatch(1);
        private final CountDownLatch release = new CountDownLatch(1);
        private volatile boolean armed;

        ForceGate(LogIoObserver.ForceTarget target) {
            this.target = target;
        }

        void arm() {
            armed = true;
        }

        void forced(LogIoObserver.ForceTarget actual) {
            if (!armed || target != actual) {
                return;
            }
            armed = false;
            entered.countDown();
            try {
                assertTrue(release.await(10, TimeUnit.SECONDS));
            } catch (InterruptedException failure) {
                Thread.currentThread().interrupt();
                throw new AssertionError(failure);
            }
        }
    }

    private static final class ManualExecutor extends AbstractExecutorService {
        private final ArrayDeque<Runnable> tasks = new ArrayDeque<>();

        @Override
        public void execute(Runnable task) {
            tasks.addLast(task);
        }

        void next() {
            tasks.removeFirst().run();
        }

        @Override
        public void shutdown() {}

        @Override
        public List<Runnable> shutdownNow() {
            var pending = List.copyOf(tasks);
            tasks.clear();
            return pending;
        }

        @Override
        public boolean isShutdown() {
            return false;
        }

        @Override
        public boolean isTerminated() {
            return tasks.isEmpty();
        }

        @Override
        public boolean awaitTermination(long timeout, TimeUnit unit) {
            return isTerminated();
        }
    }
}

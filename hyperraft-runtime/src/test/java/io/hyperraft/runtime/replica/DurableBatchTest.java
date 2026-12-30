package io.hyperraft.runtime.replica;

import static org.junit.jupiter.api.Assertions.*;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.runtime.replica.ReplicaElectionPersistenceTest.Fixture;
import io.hyperraft.storage.election.ElectionMetadata;
import io.hyperraft.storage.election.FileElectionMetadataStorage;
import io.hyperraft.storage.log.FileLogStorage;
import io.hyperraft.storage.log.LogIoObserver;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.LockSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Isolated;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Verifies notification coalescing independently from per-group durability.
 */
@Isolated
@Timeout(15)
final class DurableBatchTest {
    private static final NodeId NODE = new NodeId("a");
    private static final GroupId GROUP = new GroupId("group");
    private final Map<String, String> previous = new LinkedHashMap<>();

    @TempDir
    Path root;

    @BeforeEach
    void enable() {
        for (String key : List.of("journalV2", "orderedWrites", "writePipeline",
                "coordinatedWrites", "pacedOffers", "batchPolicy", "adaptiveAck")) {
            String property = "hyperraft.experimental." + key;
            previous.put(property, System.setProperty(property, "true"));
        }
    }

    @AfterEach
    void restore() {
        previous.forEach((key, value) -> {
            if (value == null) {
                System.clearProperty(key);
            } else {
                System.setProperty(key, value);
            }
        });
    }

    @Test
    void oneHintPerPassLeavesEachOutcomeIndependent() {
        var batch = new CompletionBatch();
        var pauses = new AtomicInteger();
        var idle = new ReplicaIdlePolicy(List::of, false, ignored -> pauses.incrementAndGet());
        batch.beginPass();
        assertTrue(batch.signal());
        assertFalse(batch.signal());
        batch.finishPass(idle, List.of(), ReplicaTurn.IDLE);
        assertEquals(0, pauses.get());
        batch.beginPass();
        batch.finishPass(idle, List.of(), ReplicaTurn.IDLE);
        assertEquals(1, pauses.get());
        assertTrue(batch.signal());
    }

    @Test
    void workerWakesParkedDispatcherAndPreservesOtherGroupFailure() throws Exception {
        var batch = new CompletionBatch();
        var armed = new CountDownLatch(1);
        var first = new StorageCompletionSignal();
        var second = new StorageCompletionSignal();
        var success = new CompletableFuture<Void>();
        var failure = new CompletableFuture<Void>();
        try (var executor = Executors.newSingleThreadExecutor()) {
            var owner = executor.submit(() -> {
                first.observeOwner(batch);
                second.observeOwner(batch);
                batch.beginPass();
                var idle = new ReplicaIdlePolicy(List::of, false, ignored -> {
                    armed.countDown();
                    while (!success.isDone() && !Thread.currentThread().isInterrupted()) {
                        LockSupport.park(batch);
                    }
                });
                batch.finishPass(idle, List.of(), ReplicaTurn.IDLE);
            });
            try {
                assertTrue(armed.await(2, TimeUnit.SECONDS));
                new StorageExecution(() -> {}, success, first).run();
                new StorageExecution(() -> {
                    throw new IllegalStateException("failed force");
                }, failure, second).run();
                owner.get(2, TimeUnit.SECONDS);
                assertFalse(success.isCompletedExceptionally());
                assertTrue(failure.isCompletedExceptionally());
                assertFalse(batch.signal());
            } finally {
                owner.cancel(true);
            }
        }
    }

    @Test
    void appendAdmittedByLocalReceiptSharesForceButNotCommit() throws Exception {
        List<LogIoObserver.ForceTarget> forces = new ArrayList<>();
        try (var lane = new PublicationLane(); var fixture = new Fixture(root, 2, new LogIoObserver() {
            @Override
            public void forced(ForceTarget target, long durationNanos) {
                forces.add(target);
            }
        })) {
            fixture.electAndCommitNoOp();
            forces.clear();
            var writes = fixture.enqueueWrites(32);
            fixture.replica.step();
            fixture.acknowledgeFromB(fixture.sentAfterIndexTwo().getFirst(), 33);
            fixture.replica.routePublications(lane);
            var refill = writes.getLast().thenApply(entry -> fixture.enqueueWrites(32));
            fixture.stepWithIo();
            var next = refill.get(2, TimeUnit.SECONDS);
            assertTrue(next.stream().noneMatch(CompletableFuture::isDone));
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
            while (!next.getLast().isDone() && System.nanoTime() < deadline) {
                fixture.replica.step();
                LockSupport.parkNanos(100_000);
            }
            assertEquals(65, next.getLast().get(1, TimeUnit.SECONDS).index());
            assertEquals(List.of(LogIoObserver.ForceTarget.DATA, LogIoObserver.ForceTarget.DATA), forces);
            var recovered = new FileLogStorage(root, NODE, GROUP);
            assertEquals(65, recovered.lastIndex());
            assertEquals(33, recovered.commitIndex());
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void rejectionOrStopBeforeSubmitAbortsOnlyUnsentWork(boolean reject) {
        try (var lane = new PublicationLane(); var executor = Executors.newSingleThreadExecutor()) {
            var storage = open();
            storage.start(executor);
            storage.routePublications(lane);
            var receipt = new CompletableFuture<LogEntry>();
            var releases = new AtomicInteger();
            var failed = new AtomicInteger();
            storage.submitCommit(1, () -> fail("unexpected force"), () -> fail("early commit"),
                    cause -> failed.incrementAndGet());
            var drained = storage.pendingCompletion();
            assertTrue(storage.awaitingTailDispatch());
            assertTrue(storage.attachToTail(suffix(receipt, releases), new ReplicaWriteTimeline("a", "group")));
            if (reject) {
                lane.close();
                assertThrows(RejectedExecutionException.class, storage::dispatchTail);
            }
            storage.stop(new IllegalStateException("stop"));
            assertTrue(drained.isCompletedExceptionally());
            assertTrue(receipt.isCompletedExceptionally());
            assertEquals(1, releases.get());
            assertEquals(1, failed.get());
            assertEquals(0, storage.log().commitIndex());
        }
    }

    @Test
    void unpairedTailCommitsOnTheSameTurnAndCollectsExactlyOnce() throws Exception {
        try (var lane = new PublicationLane(); var executor = Executors.newSingleThreadExecutor()) {
            var storage = open();
            storage.start(executor);
            storage.routePublications(lane);
            var completed = new AtomicInteger();
            storage.submitCommit(1, () -> storage.log().commit(1),
                    completed::incrementAndGet, cause -> fail(cause));
            storage.dispatchTail();
            storage.dispatchTail();
            storage.pendingCompletion().get(3, TimeUnit.SECONDS);
            assertEquals(0, completed.get());
            assertTrue(storage.complete());
            assertFalse(storage.complete());
            assertEquals(1, completed.get());
            assertEquals(1, new FileLogStorage(root, NODE, GROUP).commitIndex());
        }
    }

    @Test
    void stopAfterHandoffKeepsTheActualWorkerDrain() throws Exception {
        var release = new CompletableFuture<Void>();
        try (var lane = new PublicationLane(); var executor = Executors.newSingleThreadExecutor()) {
            var storage = open();
            storage.start(executor);
            storage.routePublications(lane);
            storage.submitCommit(1, release::join, () -> fail("late completion"), cause -> {});
            var drained = storage.pendingCompletion();
            try {
                storage.dispatchTail();
                storage.stop(new IllegalStateException("stop"));
                assertFalse(drained.isDone());
            } finally {
                release.complete(null);
            }
            drained.get(3, TimeUnit.SECONDS);
            assertFalse(storage.complete());
        }
    }

    @Test
    void onlyAnAcceptedUnfinishedPublicationCanArmItsActualCompletionOwner() throws Exception {
        var release = new CompletableFuture<Void>();
        try (var lane = new PublicationLane(); var executor = Executors.newSingleThreadExecutor()) {
            var storage = open();
            storage.start(executor);
            storage.routePublications(lane);
            var events = lane.completions();
            storage.submitCommit(1, release::join, () -> {}, cause -> fail(cause));
            assertFalse(storage.awaitingPublication(events));
            try {
                storage.dispatchTail();
                assertTrue(storage.awaitingPublication(events));
                assertFalse(storage.awaitingPublication(new CompletionBatch()));
                assertFalse(executor.submit(() -> storage.awaitingPublication(events)).get(3, TimeUnit.SECONDS));
            } finally {
                release.complete(null);
            }
            storage.pendingCompletion().get(3, TimeUnit.SECONDS);
            assertFalse(storage.awaitingPublication(events));
            assertTrue(storage.complete());
            assertFalse(storage.awaitingPublication(events));
            storage.stop(new IllegalStateException("stop"));
        }
    }

    /**
     * A blocked sibling occupies the shared writer. The leader uses the
     * real fallback path with a controlled executor. The test can observe
     * readiness and completion independently without racing a timeout.
     */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void readOrSealWakesAQuietLeaderWhileFallbackForceIsOutstanding(boolean read) throws Exception {
        var release = new CompletableFuture<Void>();
        try (var fixture = new Fixture(root, 2, LogIoObserver.DISABLED);
             var lane = new PublicationLane()) {
            fixture.electAndCommitNoOp();
            var replica = fixture.replica;
            replica.routePublications(lane);
            var events = lane.completions();
            lane.execute(new StorageExecution(release::join, new CompletableFuture<>(),
                    new StorageCompletionSignal()), fixture.executor);
            var receipt = replica.append(new byte[] {2});
            try {
                replica.step();
                replica.step();
                assertFalse(receipt.isDone());
                events.beginPass();
                assertFalse(replica.armPublication(new CompletionBatch(), 0));
                assertFalse(replica.armPublication(events, Long.MAX_VALUE));
                assertTrue(replica.armPublication(events, 0));
                if (read) {
                    var reply = replica.readIndex(System.nanoTime() + TimeUnit.SECONDS.toNanos(3));
                    assertFalse(reply.isDone());
                    assertTrue(events.ready());
                    assertFalse(replica.armPublication(events, 0));
                } else {
                    fixture.enqueueWrites(31);
                    assertFalse(events.ready());
                    fixture.enqueueWrites(1);
                    assertTrue(events.ready());
                    assertFalse(replica.armPublication(events, 0));
                }
                assertEquals(1, fixture.log.lastIndex());
                assertEquals(1, fixture.log.commitIndex());
            } finally {
                release.complete(null);
                events.beginPass();
                fixture.executor.completeNext();
            }
            assertTrue(events.ready());
            assertFalse(replica.armPublication(events, 0));
            assertFalse(receipt.isDone());
            replica.step();
            assertEquals(2, receipt.get(2, TimeUnit.SECONDS).index());
            assertEquals(1, fixture.log.commitIndex());
        }
    }

    private ReplicaStorage open() {
        var log = new FileLogStorage(root, NODE, GROUP);
        log.append(new LogEntry(1, 1, new byte[] {1}));
        return new ReplicaStorage(new FileElectionMetadataStorage(root, NODE, GROUP), log,
                () -> {}, new ElectionMetadata(1, null));
    }

    private static LeaderPublication suffix(CompletableFuture<LogEntry> receipt, AtomicInteger releases) {
        byte[] payload = {2};
        var request = new ReplicaInbox.Append(payload, receipt, null);
        var entry = new LogEntry(2, 1, payload);
        return LeaderPublication.single(new LeaderAppendBatch(List.of(request),
                List.of(entry), releases::incrementAndGet));
    }
}

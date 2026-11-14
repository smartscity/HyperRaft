package io.hyperraft.server.write;

import io.hyperraft.consensus.leadership.ReplicaRole;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.runtime.failure.RuntimeFailure;
import io.hyperraft.runtime.state.ApplyStatus;
import io.hyperraft.transport.rpc.WriteStatus;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class WriteReceiptTest {
    @Test
    void repeatedPublicationCoalescesUntilConsumedThenCanSignalAgain(@TempDir Path directory) {
        try (var fixture = new WriteReceiptFixture(directory);
             var application = fixture.reserve();
             var receipt = fixture.receipt(application, new CompletableFuture<>())) {
            var ready = new ConcurrentLinkedQueue<WriteReceipt>();
            var wakes = new AtomicInteger();
            receipt.subscribe(ready, wakes::incrementAndGet,
                    WriteReceiptFixture::leader, WriteReceiptFixture::state);
            fixture.publishInvalidation();
            fixture.publishInvalidation();
            assertEquals(1, ready.size());
            assertEquals(1, wakes.get());
            assertSame(receipt, ready.poll());
            receipt.consumed();
            fixture.publishInvalidation();
            assertEquals(1, ready.size());
            assertEquals(2, wakes.get());
            receipt.close();
            fixture.publishInvalidation();
            assertTrue(ready.isEmpty());
            assertEquals(2, wakes.get());
        }
    }

    @Test
    void successfulAppendWithoutPublicationDoesNotQueueAReceipt(@TempDir Path directory) {
        try (var fixture = new WriteReceiptFixture(directory);
             var application = fixture.reserve()) {
            var append = new CompletableFuture<LogEntry>();
            var ready = new ConcurrentLinkedQueue<WriteReceipt>();
            var wakes = new AtomicInteger();
            try (var receipt = fixture.receipt(application, append)) {
                receipt.subscribe(ready, wakes::incrementAndGet,
                        WriteReceiptFixture::leader, WriteReceiptFixture::state);
                assertTrue(ready.isEmpty());
                append.complete(new LogEntry(1, 1, new byte[] {1}));
                assertTrue(ready.isEmpty());
                assertEquals(0, wakes.get());
                fixture.publishInvalidation();
                assertSame(receipt, ready.poll());
                assertEquals(1, wakes.get());
            }
        }
    }

    @Test
    void appendFailureStillSignalsAndPreservesItsOutcomePrecedence(@TempDir Path directory) {
        try (var fixture = new WriteReceiptFixture(directory);
             var application = fixture.reserve()) {
            var append = new CompletableFuture<LogEntry>();
            var ready = new ConcurrentLinkedQueue<WriteReceipt>();
            try (var receipt = fixture.receipt(application, append)) {
                receipt.subscribe(ready, () -> {},
                        WriteReceiptFixture::leader, WriteReceiptFixture::state);
                append.completeExceptionally(new RuntimeFailure(RuntimeFailure.Reason.BACKPRESSURE));
                assertSame(receipt, ready.poll());
                assertEquals(WriteStatus.BACKPRESSURE,
                        receipt.outcome(WriteReceiptFixture.view(ReplicaRole.FOLLOWER, 2, false),
                                WriteReceiptFixture.state(ApplyStatus.APPLY_FAILED), Long.MAX_VALUE).status());
            }
        }
    }

    @Test
    void rememberedPublicationAndLaterAppendCannotLoseTheSecondCheck(@TempDir Path directory) {
        try (var fixture = new WriteReceiptFixture(directory);
             var application = fixture.reserve()) {
            fixture.publishInvalidation();
            var append = new CompletableFuture<LogEntry>();
            var ready = new ConcurrentLinkedQueue<WriteReceipt>();
            try (var receipt = fixture.receipt(application, append)) {
                receipt.subscribe(ready, () -> {},
                        WriteReceiptFixture::leader, WriteReceiptFixture::state);
                assertSame(receipt, ready.poll());
                receipt.consumed();
                append.complete(new LogEntry(1, 1, new byte[] {1}));
                assertSame(receipt, ready.poll());
                assertTrue(ready.isEmpty());
            }
        }
    }

    @Test
    void publicationAfterSubscriptionAndBeforeAppendAlsoRechecks(@TempDir Path directory) {
        try (var fixture = new WriteReceiptFixture(directory);
             var application = fixture.reserve()) {
            var append = new CompletableFuture<LogEntry>();
            var ready = new ConcurrentLinkedQueue<WriteReceipt>();
            try (var receipt = fixture.receipt(application, append)) {
                receipt.subscribe(ready, () -> {},
                        WriteReceiptFixture::leader, WriteReceiptFixture::state);
                fixture.publishInvalidation();
                assertSame(receipt, ready.poll());
                receipt.consumed();
                append.complete(new LogEntry(1, 1, new byte[] {1}));
                assertSame(receipt, ready.poll());
            }
        }
    }

    @Test
    void initialFenceReadsHappenAfterBothSubscriptions(@TempDir Path directory) {
        try (var fixture = new WriteReceiptFixture(directory);
             var application = fixture.reserve()) {
            var append = new CompletableFuture<LogEntry>();
            var ready = new ConcurrentLinkedQueue<WriteReceipt>();
            var reads = new ArrayList<String>();
            try (var receipt = fixture.receipt(application, append)) {
                receipt.subscribe(ready, () -> {}, () -> {
                    assertThrows(IllegalStateException.class, () -> application.onCompletion(() -> {}));
                    assertEquals(1, append.getNumberOfDependents());
                    reads.add("replica");
                    return WriteReceiptFixture.leader();
                }, () -> {
                    assertEquals(1, append.getNumberOfDependents());
                    reads.add("apply");
                    return WriteReceiptFixture.state();
                });
                assertEquals(java.util.List.of("replica", "apply"), reads);
                assertTrue(ready.isEmpty());
            }
        }
    }

    @Test
    void invalidationBeforeReservationIsCaughtByFreshInitialFence(@TempDir Path directory) {
        try (var fixture = new WriteReceiptFixture(directory)) {
            fixture.publishInvalidation();
            for (var current : java.util.List.of(
                    WriteReceiptFixture.view(ReplicaRole.FOLLOWER, 1, true),
                    WriteReceiptFixture.view(ReplicaRole.LEADER, 2, true),
                    WriteReceiptFixture.view(ReplicaRole.LEADER, 1, false))) {
                try (var application = fixture.reserve();
                     var receipt = fixture.receipt(application, new CompletableFuture<>())) {
                    var ready = new ConcurrentLinkedQueue<WriteReceipt>();
                    receipt.subscribe(ready, () -> {}, () -> current, WriteReceiptFixture::state);
                    assertSame(receipt, ready.poll());
                    assertEquals(WriteStatus.UNKNOWN_OUTCOME,
                            receipt.outcome(current, WriteReceiptFixture.state(), System.nanoTime()).status());
                }
            }
        }
    }

    @Test
    void initialApplyFailureSignalsWithoutAppendCompletion(@TempDir Path directory) {
        try (var fixture = new WriteReceiptFixture(directory);
             var application = fixture.reserve();
             var receipt = fixture.receipt(application, new CompletableFuture<>())) {
            var ready = new ConcurrentLinkedQueue<WriteReceipt>();
            receipt.subscribe(ready, () -> {}, WriteReceiptFixture::leader,
                    () -> WriteReceiptFixture.state(ApplyStatus.APPLY_FAILED));
            assertSame(receipt, ready.poll());
            assertEquals(WriteStatus.APPLY_FAILED,
                    receipt.outcome(WriteReceiptFixture.leader(),
                            WriteReceiptFixture.state(ApplyStatus.APPLY_FAILED), System.nanoTime()).status());
        }
    }

    @Test
    void closedReceiptCannotRequeueAndDoesNotCancelAppend(@TempDir Path directory) {
        try (var fixture = new WriteReceiptFixture(directory);
             var application = fixture.reserve()) {
            var append = new CompletableFuture<LogEntry>();
            var ready = new ConcurrentLinkedQueue<WriteReceipt>();
            var receipt = fixture.receipt(application, append);
            receipt.subscribe(ready, () -> {}, WriteReceiptFixture::leader, WriteReceiptFixture::state);
            fixture.publishInvalidation();
            assertEquals(1, ready.size());
            receipt.close();
            receipt.close();
            assertTrue(ready.isEmpty());
            assertFalse(append.isCancelled());
            assertTrue(append.complete(new LogEntry(1, 1, new byte[] {1})));
            fixture.publishInvalidation();
            assertTrue(ready.isEmpty());
        }
    }
}

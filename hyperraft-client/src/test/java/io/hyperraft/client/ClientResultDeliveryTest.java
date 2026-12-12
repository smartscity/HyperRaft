package io.hyperraft.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import io.hyperraft.client.request.ClientResultDelivery;
import io.hyperraft.transport.rpc.QueryStatus;
import io.hyperraft.transport.rpc.WriteStatus;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

@Timeout(10)
final class ClientResultDeliveryTest {
    @Test
    void saturatedReentryRefusesBeforeDispatchAndLeavesWorkersUsable() throws Exception {
        try (var delivery = new ClientResultDelivery(2)) {
            var both = new CountDownLatch(2);
            var rejected = new CountDownLatch(2);
            var completions = new java.util.ArrayList<CompletableFuture<Void>>();
            for (int i = 0; i < 2; i++) {
                var source = new CompletableFuture<Integer>();
                completions.add(delivery.write(() -> source).thenRun(() -> {
                    both.countDown();
                    await(both);
                    var nested = delivery.query(() -> fail("must not send")).toCompletableFuture();
                    assertEquals(QueryStatus.BACKPRESSURE, assertInstanceOf(QueryFailure.class,
                            assertThrows(CompletionException.class, nested::join).getCause()).status());
                    rejected.countDown();
                    await(rejected);
                }).toCompletableFuture());
                source.complete(i);
            }
            for (var completion : completions) {
                completion.get(4, TimeUnit.SECONDS);
            }
            var next = new CompletableFuture<Integer>();
            var result = delivery.write(() -> next);
            next.complete(42);
            assertEquals(42, result.toCompletableFuture().get(2, TimeUnit.SECONDS));
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            assertTrue(latch.await(3, TimeUnit.SECONDS));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(interrupted);
        }
    }

    @Test
    void shutdownRetainsReservationsAndRejectsNewWorkBeforeSubmission() throws Exception {
        try (var delivery = new ClientResultDelivery(2)) {
            var first = new CompletableFuture<Integer>();
            var second = new CompletableFuture<Integer>();
            var write = delivery.write(() -> first).toCompletableFuture();
            var read = delivery.query(() -> second).toCompletableFuture();
            var overload = delivery.write(() -> fail("must not send")).toCompletableFuture();
            assertEquals(WriteStatus.BACKPRESSURE, assertInstanceOf(WriteFailure.class,
                    assertThrows(CompletionException.class, overload::join).getCause()).status());
            delivery.close();
            var stopped = delivery.query(() -> fail("must not send")).toCompletableFuture();
            assertEquals(QueryStatus.SERVER_STOPPED, assertInstanceOf(QueryFailure.class,
                    assertThrows(CompletionException.class, stopped::join).getCause()).status());
            second.complete(2);
            first.completeExceptionally(new WriteFailure(WriteStatus.UNKNOWN_OUTCOME));
            assertEquals(2, read.get(3, TimeUnit.SECONDS));
            assertEquals(WriteStatus.UNKNOWN_OUTCOME, assertInstanceOf(WriteFailure.class,
                    assertThrows(CompletionException.class, write::join).getCause()).status());
        }
    }

    @Test
    void blockedCallbacksBoundTheQueueAndCannotDiscardAcceptedResultsOnClose() throws Exception {
        var entered = new CountDownLatch(2);
        var release = new CountDownLatch(1);
        try (var delivery = new ClientResultDelivery(2)) {
            for (int i = 0; i < 2; i++) {
                var source = new CompletableFuture<Integer>();
                delivery.write(() -> source).thenRun(() -> {
                    entered.countDown();
                    try {
                        release.await(5, TimeUnit.SECONDS);
                    } catch (InterruptedException failure) {
                        Thread.currentThread().interrupt();
                    }
                });
                source.complete(i);
            }
            assertTrue(entered.await(3, TimeUnit.SECONDS));
            var source = new CompletableFuture<Integer>();
            var first = delivery.query(() -> source).toCompletableFuture();
            var second = delivery.write(() -> source).toCompletableFuture();
            source.complete(77);
            var refused = delivery.query(() -> fail("must not send")).toCompletableFuture();
            assertEquals(QueryStatus.BACKPRESSURE, assertInstanceOf(QueryFailure.class,
                    assertThrows(CompletionException.class, refused::join).getCause()).status());
            delivery.close();
            release.countDown();
            assertEquals(77, first.get(3, TimeUnit.SECONDS));
            assertEquals(77, second.get(3, TimeUnit.SECONDS));
        } finally {
            release.countDown();
        }
    }

    @Test
    void synchronousFailuresRestoreCapacityAndCancellationReachesSource() {
        try (var delivery = new ClientResultDelivery(2)) {
            for (int i = 0; i < 3; i++) {
                assertThrows(IllegalArgumentException.class, () -> delivery.write(() -> {
                    throw new IllegalArgumentException();
                }));
                assertEquals(42, delivery.query(() -> CompletableFuture.completedFuture(42))
                        .toCompletableFuture().join());
            }
            var source = new CompletableFuture<Integer>();
            assertTrue(delivery.query(() -> source).toCompletableFuture().cancel(false));
            assertTrue(source.isCancelled());
        }
    }
}

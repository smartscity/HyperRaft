package io.hyperraft.runtime.precompute;

import io.hyperraft.runtime.config.AppendSettings;
import java.time.Duration;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Covers queue credits across active dependency batches, cancellation and shutdown.
 */
class PrecomputationQueueTest {
    @Test
    void timeoutCallbackCrossingBatchDeadlineSettlesWaitersButRetainsCreditsUntilApply() {
        var queue = new PrecomputationQueue<String, String>(new AppendSettings(
                2, 65536, 2, 49152, Duration.ZERO));
        var clock = new AtomicLong(10);
        var first = queue.offer("first", 8, 10);
        var last = queue.offer("last", 8, 20);
        var flight = new PrecomputedLane.Flight<>(queue, queue.drain(1), 7);
        first.whenComplete((ignored, failure) -> clock.set(20));

        assertTrue(flight.expire(clock::get));
        assertEquals(20, clock.get());
        for (var result : java.util.List.of(first, last)) {
            assertTrue(result.isDone());
            var failure = assertThrows(CompletionException.class, result::join);
            assertEquals(PrecomputationFailure.Reason.UNKNOWN_OUTCOME,
                    assertInstanceOf(PrecomputationFailure.class, failure.getCause()).reason());
        }
        assertTrue(queue.offer("before apply", 8, 30).isCompletedExceptionally());

        flight.release();
        assertFalse(queue.offer("after apply", 8, 30).isDone());
        queue.close();
    }

    @Test
    void unavailableAppliedResultTerminatesRemainingWaitersExactlyOnce() {
        var queue = new PrecomputationQueue<String, String>(new AppendSettings(
                2, 65536, 2, 49152, Duration.ZERO));
        var first = queue.offer("first", 8, 10);
        var last = queue.offer("last", 8, 20);
        var flight = new PrecomputedLane.Flight<>(queue, queue.drain(1), 7);
        assertFalse(flight.expire(() -> 10));
        assertTrue(first.isCompletedExceptionally());
        assertFalse(last.isDone());
        assertTrue(queue.offer("before apply", 8, 30).isCompletedExceptionally());

        flight.fail(PrecomputationFailure.Reason.UNKNOWN_OUTCOME);
        assertTrue(last.isDone());
        var failure = assertThrows(CompletionException.class, last::join);
        assertEquals(PrecomputationFailure.Reason.UNKNOWN_OUTCOME,
                assertInstanceOf(PrecomputationFailure.class, failure.getCause()).reason());
        flight.release();
        assertFalse(queue.offer("one", 8, 30).isDone());
        assertFalse(queue.offer("two", 8, 30).isDone());
        assertTrue(queue.offer("over capacity", 8, 30).isCompletedExceptionally());
        queue.close();
    }

    @Test
    void expiryAndCancellationReclaimOnlyUnsentCreditsWhileActiveWaits() {
        var queue = new PrecomputationQueue<String, String>(new AppendSettings(
                3, 65536, 1, 49152, Duration.ZERO));
        long now = System.nanoTime();
        var active = queue.offer("active", 32768, now + 10);
        var batch = queue.drain(now);
        var later = queue.offer("later", 16384, now + 100);
        var earlier = queue.offer("earlier", 16384, now + 20);
        assertFalse(queue.expire(now + 19));
        assertTrue(queue.expire(now + 20));
        var timeout = assertThrows(CompletionException.class, earlier::join);
        assertEquals(PrecomputationFailure.Reason.TIMEOUT,
                assertInstanceOf(PrecomputationFailure.class, timeout.getCause()).reason());
        assertFalse(active.isDone());
        assertFalse(later.isDone());
        assertTrue(later.cancel(false));
        assertTrue(queue.expire(now + 21));
        var replacement = queue.offer("replacement", 32768, now + 100);
        assertFalse(replacement.isDone());
        assertTrue(queue.offer("excess", 1, now + 100).isCompletedExceptionally());
        queue.release(batch);
        queue.close();
        assertTrue(replacement.isCompletedExceptionally());
        assertFalse(active.isDone());
    }

    @Test
    void activeBatchRetainsCapacityUntilItsDependencyCompletes() {
        var queue = new PrecomputationQueue<String, String>(new AppendSettings(
                2, 65536, 2, 49152, Duration.ZERO));
        long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        var first = queue.offer("one", 8, deadline);
        var second = queue.offer("two", 8, deadline);
        var batch = queue.drain(System.nanoTime());
        assertEquals(2, batch.size());
        first.cancel(false);
        assertTrue(queue.offer("three", 8, deadline).isCompletedExceptionally());
        queue.release(batch);
        assertFalse(queue.offer("three", 8, deadline).isDone());
        queue.close();
        assertTrue(queue.offer("four", 8, deadline).isCompletedExceptionally());
        assertFalse(second.isDone(), "the lane, not the ingress queue, owns active completion");
    }

    @Test
    void expiredQueuedCallbacksMayReenterAdmissionWithoutCorruptingIteration() {
        var queue = new PrecomputationQueue<String, String>(AppendSettings.defaults());
        var expired = queue.offer("expired", 8, System.nanoTime() - 1);
        expired.whenComplete((ignored, failure) -> queue.offer("new", 8,
                System.nanoTime() + Duration.ofSeconds(10).toNanos()));
        var batch = queue.drain(System.nanoTime());
        assertTrue(expired.isCompletedExceptionally());
        assertEquals("new", batch.getFirst().command());
        queue.release(batch);
        queue.close();
    }

    @Test
    void byteAdmissionAndCloseAreBoundedAndTerminal() {
        var queue = new PrecomputationQueue<String, String>(new AppendSettings(
                8, 32768 + 33, 4, 49152, Duration.ZERO));
        long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        var first = queue.offer("large", 32768, deadline);
        assertTrue(queue.offer("too-large", 64, deadline).isCompletedExceptionally());
        queue.close();
        assertTrue(first.isCompletedExceptionally());
        assertTrue(queue.drain(System.nanoTime()).isEmpty());
    }
}

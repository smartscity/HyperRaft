package io.hyperraft.runtime.precompute;

import io.hyperraft.runtime.config.AppendSettings;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Covers queue credits across active dependency batches, cancellation and shutdown.
 */
class PrecomputationQueueTest {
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

package io.hyperraft.observability.metric;

import org.junit.jupiter.api.Test;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

final class StorageQueueObservationTest {
    @Test
    void queueWaitIsRecordedAtWorkerStartAndPreservesTaskFailure() {
        try (var registry = new PrometheusObservationRegistry("cluster", "node", false)) {
            var observation = StorageIoObservation.bind(registry);
            AtomicInteger calls = new AtomicInteger();
            IllegalStateException failure = new IllegalStateException("disk failure");
            Runnable work = observation.queued(() -> {
                calls.incrementAndGet();
                throw failure;
            });
            assertTrue(registry.scrape().contains(
                    "hyperraft_storage_queue_wait_seconds_count{cluster_id=\"cluster\",node_id=\"node\"} 0"));
            assertSame(failure, assertThrows(IllegalStateException.class, work::run));
            assertEquals(1, calls.get());
            assertTrue(registry.scrape().contains(
                    "hyperraft_storage_queue_wait_seconds_count{cluster_id=\"cluster\",node_id=\"node\"} 1"));
            assertFalse(registry.scrape().contains("group_id="));
        }
    }

    @Test
    void disabledObservationDoesNotWrapWork() {
        Runnable work = () -> { };
        assertSame(work, StorageIoObservation.disabled().queued(work));
        assertEquals(0, StateObservation.disabled().queuedAt());
    }
}

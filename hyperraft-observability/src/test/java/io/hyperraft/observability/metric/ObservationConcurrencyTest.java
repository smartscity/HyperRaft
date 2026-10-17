package io.hyperraft.observability.metric;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.observability.catalog.MetricId;
import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ObservationConcurrencyTest {
    @Test
    void concurrentGroupPublicationsRetainTheCombinedSegmentCount() throws Exception {
        try (PausedGaugeRegistry registry = new PausedGaugeRegistry(
                MetricId.STORAGE_SEGMENTS, Map.of(), 1)) {
            var observation = StorageSegmentObservation.bind(registry);
            var first = observation.group(new GroupId("first"));
            var second = observation.group(new GroupId("second"));
            registry.interleave(() -> first.publish(1, 100), () -> second.publish(2, 200));
            assertEquals(3, registry.sample("hyperraft_storage_segments"));
            assertEquals(300, registry.sample("hyperraft_storage_active_segment_bytes"));
        }
    }

    @Test
    void concurrentGroupPublicationsRetainTheCombinedActiveBytes() throws Exception {
        try (PausedGaugeRegistry registry = new PausedGaugeRegistry(
                MetricId.STORAGE_ACTIVE_SEGMENT_BYTES, Map.of(), 100)) {
            var observation = StorageSegmentObservation.bind(registry);
            var first = observation.group(new GroupId("first"));
            var second = observation.group(new GroupId("second"));
            registry.interleave(() -> first.publish(1, 100), () -> second.publish(2, 200));
            assertEquals(3, registry.sample("hyperraft_storage_segments"));
            assertEquals(300, registry.sample("hyperraft_storage_active_segment_bytes"));
        }
    }

    @Test
    void concurrentWithdrawalRetainsOnlyTheRemainingGroupInventory() throws Exception {
        try (PausedGaugeRegistry registry = new PausedGaugeRegistry(
                MetricId.STORAGE_SEGMENTS, Map.of(), 3)) {
            var observation = StorageSegmentObservation.bind(registry);
            var first = observation.group(new GroupId("first"));
            var secondId = new GroupId("second");
            observation.group(secondId).publish(2, 200);
            registry.interleave(() -> first.publish(1, 100), () -> observation.unregister(secondId));
            assertEquals(1, registry.sample("hyperraft_storage_segments"));
            assertEquals(100, registry.sample("hyperraft_storage_active_segment_bytes"));
        }
    }

    @Test
    void admissionAndCompletionLeaveNoIdleQueueDepth() throws Exception {
        try (PausedGaugeRegistry registry = queueRegistry(MetricId.RUNTIME_QUEUE_DEPTH)) {
            var slot = NodeQueueObservation.bind(registry).pendingAdmin(256);
            registry.interleave(slot::admitted, slot::drained);
            assertEquals(0, registry.queueSample("hyperraft_runtime_queue_depth"));
        }
    }

    @Test
    void concurrentAdmissionsRetainTheLifetimeHighWatermark() throws Exception {
        try (PausedGaugeRegistry registry = queueRegistry(MetricId.RUNTIME_QUEUE_HIGH_WATERMARK)) {
            var queues = NodeQueueObservation.bind(registry);
            var first = queues.pendingAdmin(2);
            var second = queues.pendingAdmin(2);
            registry.interleave(first::admitted, second::admitted);
            first.drained();
            second.drained();
            assertEquals(2, registry.queueSample("hyperraft_runtime_queue_high_watermark"));
            assertEquals(0, registry.queueSample("hyperraft_runtime_queue_depth"));
        }
    }

    @Test
    void concurrentSlotCreationRetainsTheCombinedCapacity() throws Exception {
        try (PausedGaugeRegistry registry = queueRegistry(MetricId.RUNTIME_QUEUE_CAPACITY)) {
            var queues = NodeQueueObservation.bind(registry);
            registry.interleave(() -> queues.pendingAdmin(1), () -> queues.pendingAdmin(2));
            assertEquals(3, registry.queueSample("hyperraft_runtime_queue_capacity"));
        }
    }

    @Test
    void closingDuringAdmissionRemovesDepthAndCapacityExactlyOnce() throws Exception {
        try (PausedGaugeRegistry registry = queueRegistry(MetricId.RUNTIME_QUEUE_DEPTH)) {
            var slot = NodeQueueObservation.bind(registry).pendingAdmin(2);
            registry.interleave(slot::admitted, slot::close);
            slot.close();
            slot.admitted();
            slot.drained();
            assertEquals(0, registry.queueSample("hyperraft_runtime_queue_depth"));
            assertEquals(0, registry.queueSample("hyperraft_runtime_queue_capacity"));
        }
    }

    private static PausedGaugeRegistry queueRegistry(MetricId target) {
        return new PausedGaugeRegistry(target, Map.of("queue", "admin_pending"), 1);
    }

    /**
     * Pauses one bound gauge immediately before publication to expose stale writes.
     *
     * <p>The competing writer either finishes or waits on the aggregate owner's
     * monitor before the paused writer resumes. Both test threads are joined;
     * no sleeps, production hooks, or load-dependent repetitions are required.
     */
    private static final class PausedGaugeRegistry implements ObservationRegistry {
        private final PrometheusObservationRegistry delegate =
                new PrometheusObservationRegistry("test", "node", false);
        private final MetricId target;
        private final Map<String, String> targetLabels;
        private final double pausedValue;
        private final CountDownLatch paused = new CountDownLatch(1);
        private final CountDownLatch resume = new CountDownLatch(1);
        private final AtomicBoolean armed = new AtomicBoolean(true);

        private PausedGaugeRegistry(MetricId target, Map<String, String> targetLabels,
                                    double pausedValue) {
            this.target = target;
            this.targetLabels = targetLabels;
            this.pausedValue = pausedValue;
        }

        void interleave(Runnable first, Runnable second) throws Exception {
            var failure = new AtomicReference<Throwable>();
            Thread writer = writer(first, failure);
            Thread competitor = writer(second, failure);
            writer.start();
            try {
                assertTrue(paused.await(5, TimeUnit.SECONDS), "first publication did not pause");
                competitor.start();
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                while (competitor.isAlive() && competitor.getState() != Thread.State.BLOCKED
                        && System.nanoTime() < deadline) {
                    LockSupport.parkNanos(100_000);
                }
                assertTrue(!competitor.isAlive() || competitor.getState() == Thread.State.BLOCKED,
                        "competing update neither finished nor serialized with the first update");
            } finally {
                resume.countDown();
                writer.join(5000);
                competitor.join(5000);
            }
            assertFalse(writer.isAlive(), "first test writer did not terminate");
            assertFalse(competitor.isAlive(), "second test writer did not terminate");
            assertNull(failure.get(), "test writer failed");
        }

        private static Thread writer(Runnable action, AtomicReference<Throwable> failure) {
            return new Thread(() -> {
                try {
                    action.run();
                } catch (Throwable cause) {
                    failure.compareAndSet(null, cause);
                }
            }, "observation-regression-writer");
        }

        double queueSample(String metric) {
            return sample(metric, "queue=\"admin_pending\"");
        }

        double sample(String metric, String... labels) {
            return delegate.scrape().lines()
                    .filter(line -> line.startsWith(metric + "{"))
                    .filter(line -> Arrays.stream(labels).allMatch(line::contains))
                    .mapToDouble(line -> Double.parseDouble(line.substring(line.lastIndexOf(' ') + 1)))
                    .findFirst().orElseThrow();
        }

        @Override
        public GaugeHandle gauge(MetricId id, Map<String, String> labels) {
            GaugeHandle gauge = delegate.gauge(id, labels);
            if (id != target || !labels.equals(targetLabels)) {
                return gauge;
            }
            return value -> {
                if (value == pausedValue && armed.compareAndSet(true, false)) {
                    paused.countDown();
                    try {
                        if (!resume.await(10, TimeUnit.SECONDS)) {
                            throw new AssertionError("bounded publication pause timed out");
                        }
                    } catch (InterruptedException failure) {
                        Thread.currentThread().interrupt();
                        throw new AssertionError(failure);
                    }
                }
                gauge.set(value);
            };
        }

        @Override
        public CounterHandle counter(MetricId id, Map<String, String> labels) {
            return delegate.counter(id, labels);
        }

        @Override
        public HistogramHandle histogram(MetricId id, Map<String, String> labels) {
            return delegate.histogram(id, labels);
        }

        @Override
        public GroupObservation group(String id) {
            return delegate.group(id);
        }

        @Override
        public String scrape() {
            return delegate.scrape();
        }

        @Override
        public void close() {
            resume.countDown();
            delegate.close();
        }
    }
}

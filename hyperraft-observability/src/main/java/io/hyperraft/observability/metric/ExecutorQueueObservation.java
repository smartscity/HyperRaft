package io.hyperraft.observability.metric;

import io.hyperraft.observability.catalog.MetricId;
import io.hyperraft.observability.metric.ExecutorQueueSource.Lane;

import java.util.EnumMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Prebinds one depth and capacity series per shared work lane.
 */
public final class ExecutorQueueObservation {
    private record Handles(GaugeHandle depth, GaugeHandle capacity,
                           GaugeHandle highWatermark, CounterHandle rejections,
                           AtomicLong peak, AtomicLong lastRejections) {}

    private final Map<Lane, Handles> handles = new EnumMap<>(Lane.class);

    private ExecutorQueueObservation(ObservationRegistry registry) {
        for (Lane lane : Lane.values()) {
            Map<String, String> labels = Map.of("queue", lane.label());
            handles.put(lane, new Handles(
                    registry.gauge(MetricId.RUNTIME_QUEUE_DEPTH, labels),
                    registry.gauge(MetricId.RUNTIME_QUEUE_CAPACITY, labels),
                    registry.gauge(MetricId.RUNTIME_QUEUE_HIGH_WATERMARK, labels),
                    registry.counter(MetricId.RUNTIME_QUEUE_REJECTIONS, labels),
                    new AtomicLong(), new AtomicLong()));
        }
    }

    public static ExecutorQueueObservation bind(ObservationRegistry registry) {
        return new ExecutorQueueObservation(registry);
    }

    /**
     * Publishes a sampled queue state without altering its admission bound.
     */
    public void publish(Lane lane, int depth, int capacity, long rejections) {
        Handles sample = handles.get(lane);
        int boundedDepth = Math.max(0, depth);
        sample.depth().set(boundedDepth);
        sample.capacity().set(capacity);
        sample.highWatermark().set(
                sample.peak().accumulateAndGet(boundedDepth, Math::max));
        long previous = sample.lastRejections().getAndSet(rejections);
        if (rejections > previous) {
            sample.rejections().add(rejections - previous);
        }
    }
}

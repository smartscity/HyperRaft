package io.hyperraft.observability.metric;

import io.hyperraft.observability.catalog.MetricId;
import io.hyperraft.observability.metric.ExecutorQueueSource.Lane;

import java.util.EnumMap;
import java.util.Map;

/**
 * Prebinds one depth and capacity series per shared work lane.
 */
public final class ExecutorQueueObservation {
    private record Handles(GaugeHandle depth, GaugeHandle capacity) {}

    private final Map<Lane, Handles> handles = new EnumMap<>(Lane.class);

    private ExecutorQueueObservation(ObservationRegistry registry) {
        for (Lane lane : Lane.values()) {
            Map<String, String> labels = Map.of("queue", lane.label());
            handles.put(lane, new Handles(
                    registry.gauge(MetricId.RUNTIME_QUEUE_DEPTH, labels),
                    registry.gauge(MetricId.RUNTIME_QUEUE_CAPACITY, labels)));
        }
    }

    public static ExecutorQueueObservation bind(ObservationRegistry registry) {
        return new ExecutorQueueObservation(registry);
    }

    /**
     * Publishes a sampled queue state without altering its admission bound.
     */
    public void publish(Lane lane, int depth, int capacity) {
        Handles sample = handles.get(lane);
        sample.depth().set(Math.max(0, depth));
        sample.capacity().set(capacity);
    }
}

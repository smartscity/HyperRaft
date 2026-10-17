package io.hyperraft.observability.metric;

import io.hyperraft.observability.metric.ExecutorQueueSource.Lane;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

class ExecutorQueueObservationTest {
    @Test
    void samplingRetainsPeakAndCountsNewRejectionsOnce() {
        try (PrometheusObservationRegistry registry =
                     new PrometheusObservationRegistry("c", "n", false)) {
            ExecutorQueueObservation queues = ExecutorQueueObservation.bind(registry);
            queues.publish(Lane.PROTOCOL, 4, 8, 2);
            queues.publish(Lane.PROTOCOL, 1, 8, 2);
            String scrape = registry.scrape();
            assertTrue(scrape.contains("hyperraft_runtime_queue_depth{cluster_id=\"c\",node_id=\"n\",queue=\"protocol_worker\"} 1.0"));
            assertTrue(scrape.contains("hyperraft_runtime_queue_high_watermark{cluster_id=\"c\",node_id=\"n\",queue=\"protocol_worker\"} 4.0"));
            assertTrue(scrape.contains("hyperraft_runtime_queue_rejections_total{cluster_id=\"c\",node_id=\"n\",queue=\"protocol_worker\"} 2.0"));
        }
    }
}

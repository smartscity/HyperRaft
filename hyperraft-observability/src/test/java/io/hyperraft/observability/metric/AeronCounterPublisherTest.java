package io.hyperraft.observability.metric;

import io.hyperraft.observability.catalog.MetricId;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

class AeronCounterPublisherTest {
    @Test
    void cumulativeCounterUsesDeltasAndRecoversFromDriverReset() {
        try (PrometheusObservationRegistry registry =
                     new PrometheusObservationRegistry("c", "n", false)) {
            AeronCounterPublisher publisher = new AeronCounterPublisher(registry);
            publisher.poll(consumer -> consumer.accept(MetricId.AERON_BYTES_SENT, 10));
            publisher.poll(consumer -> consumer.accept(MetricId.AERON_BYTES_SENT, 13));
            assertTrue(registry.scrape().contains("hyperraft_aeron_bytes_sent_total{cluster_id=\"c\",node_id=\"n\"} 13.0"));
            publisher.poll(consumer -> consumer.accept(MetricId.AERON_BYTES_SENT, 2));
            assertTrue(registry.scrape().contains("hyperraft_aeron_bytes_sent_total{cluster_id=\"c\",node_id=\"n\"} 15.0"));
        }
    }

    @Test
    void missingCountersStayAbsentAndNativeNanosecondsBecomeSeconds() {
        try (PrometheusObservationRegistry registry =
                     new PrometheusObservationRegistry("c", "n", false)) {
            AeronCounterPublisher publisher = new AeronCounterPublisher(registry);
            publisher.poll(consumer -> consumer.accept(MetricId.AERON_CONDUCTOR_MAX_CYCLE,
                    2_000_000_000L));
            String scrape = registry.scrape();
            assertTrue(scrape.contains("hyperraft_aeron_conductor_max_cycle_seconds{"));
            assertTrue(scrape.contains("} 2.0"));
            assertTrue(!scrape.contains("hyperraft_aeron_sender_max_cycle_seconds"));
        }
    }
}

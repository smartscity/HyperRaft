package io.hyperraft.observability.metric;

import io.hyperraft.observability.catalog.MetricCatalog;
import io.hyperraft.observability.catalog.MetricId;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PrometheusObservationRegistryTest {
    @Test
    void catalogMatchesTypedIdsAndRejectsUnboundedLabels() {
        MetricCatalog catalog = MetricCatalog.load();
        assertEquals(8, catalog.maxGroupSeriesPerGroup());
        assertEquals(1024, catalog.maxActiveGroups());
        for (MetricId id : MetricId.values()) {
            assertEquals(id, catalog.descriptor(id).id());
        }
        assertThrows(IllegalArgumentException.class,
                () -> catalog.validateLabel("reason", "some arbitrary exception"));
    }

    @Test
    void counterHistogramAndJvmMetersAppearWithCatalogNames() {
        try (PrometheusObservationRegistry metrics =
                     new PrometheusObservationRegistry("cluster-a", "node-a", true)) {
            CounterHandle requests = metrics.counter(MetricId.CLIENT_REQUESTS,
                    Map.of("operation", "WRITE", "result", "SUCCESS"));
            HistogramHandle latency = metrics.histogram(MetricId.CLIENT_REQUEST_DURATION,
                    Map.of("operation", "WRITE", "result", "SUCCESS"));
            requests.increment();
            latency.record(0.01);
            String scrape = metrics.scrape();
            assertTrue(scrape.contains("hyperraft_client_requests_total"), scrape);
            assertTrue(scrape.contains("hyperraft_client_request_duration_seconds_bucket"), scrape);
            assertTrue(scrape.contains("cluster_id=\"cluster-a\""), scrape);
            assertTrue(scrape.contains("jvm_memory_used_bytes"), scrape);
            assertTrue(scrape.contains("process_cpu_usage"), scrape);
            assertTrue(scrape.lines().anyMatch(line -> line.startsWith("jvm_memory_used_bytes{")
                    && line.contains("cluster_id=\"cluster-a\"")
                    && line.contains("node_id=\"node-a\"")), scrape);
            assertThrows(IllegalArgumentException.class,
                    () -> metrics.counter(MetricId.CLIENT_REQUESTS,
                            Map.of("operation", "request-123", "result", "SUCCESS")));
        }
    }

    @Test
    void groupSeriesAreRemovedAndRegistrationIsBounded() {
        try (PrometheusObservationRegistry metrics =
                     new PrometheusObservationRegistry("c", "n", false)) {
            GroupObservation group = metrics.group("g-1");
            group.set(MetricId.RAFT_TERM, 7);
            String scrape = metrics.scrape();
            assertTrue(scrape.contains("group_id=\"g-1\""), scrape);
            assertTrue(scrape.contains("hyperraft_raft_term"), scrape);
            group.close();
            assertFalse(metrics.scrape().contains("group_id=\"g-1\""));
            for (int index = 0; index < 1024; index++) {
                metrics.group("g-" + index);
            }
            assertFalse(metrics.scrape().contains("group_id=\"excess\""));
            GroupObservation disabled = metrics.group("excess");
            disabled.set(MetricId.RAFT_TERM, 3);
            assertFalse(metrics.scrape().contains("group_id=\"excess\""));
            assertTrue(metrics.scrape().contains("hyperraft_metric_series_dropped_total"));
        }
    }
}

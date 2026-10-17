package io.hyperraft.observability.metric;

import io.hyperraft.observability.metric.ClientObservation.Operation;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

class ClientObservationTest {
    @Test
    void inflightGaugeTracksHeldCompletionCreditsByOperation() {
        try (PrometheusObservationRegistry registry =
                     new PrometheusObservationRegistry("c", "n", false)) {
            ClientObservation clients = ClientObservation.bind(registry);
            clients.inflightAccepted(Operation.WRITE);
            clients.inflightAccepted(Operation.QUERY_LINEARIZABLE);
            clients.inflightReleased(Operation.WRITE);
            String scrape = registry.scrape();
            assertTrue(scrape.contains("hyperraft_client_inflight{cluster_id=\"c\",node_id=\"n\",operation=\"WRITE\"} 0.0"));
            assertTrue(scrape.contains("hyperraft_client_inflight{cluster_id=\"c\",node_id=\"n\",operation=\"QUERY_LINEARIZABLE\"} 1.0"));
        }
    }
}

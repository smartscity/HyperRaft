package io.hyperraft.observability.export;

import io.hyperraft.observability.catalog.MetricId;
import io.hyperraft.observability.metric.PrometheusObservationRegistry;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PrometheusHttpServerTest {
    @Test
    void servesBoundedPrometheusScrape() throws Exception {
        try (PrometheusObservationRegistry observations =
                     new PrometheusObservationRegistry("c", "n", false);
             PrometheusHttpServer exporter = new PrometheusHttpServer(
                     new InetSocketAddress("127.0.0.1", 0), observations);
             HttpClient client = HttpClient.newHttpClient()) {
            observations.counter(MetricId.RAFT_LEADER_CHANGES, Map.of()).increment();
            exporter.start();
            HttpRequest request = HttpRequest.newBuilder(URI.create(
                    "http://127.0.0.1:" + exporter.address().getPort() + "/metrics")).GET().build();
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
            assertEquals(200, response.statusCode());
            assertTrue(response.headers().firstValue("Content-Type").orElse("")
                    .startsWith("text/plain"));
            assertTrue(response.body().contains("hyperraft_raft_leader_changes_total"));
        }
    }
}

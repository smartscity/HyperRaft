package io.hyperraft.control.observation;

import com.sun.net.httpserver.HttpServer;
import io.hyperraft.control.operation.ControlFailure;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.NodeId;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class NodeTelemetryTest {
    private static final NodeId NODE = new NodeId("node");
    private static final ClusterId CLUSTER = new ClusterId("cluster");
    private static final String SAMPLE = "hyperraft_storage_segments{cluster_id=\"cluster\",node_id=\"node\"} 4\n";
    private static final String DIAGNOSTICS = """
            {"clusterId":"cluster","nodeId":"node","health":"HEALTHY","groups":[
            {"groupId":"group","role":"LEADER","leaderId":"node","term":2,
            "lastLogIndex":3,"commitIndex":3,"running":true,"failed":false}]}
            """;

    @Test
    void readsConfiguredIdentityAndPreservesNonFiniteMetrics() throws Exception {
        try (Exporter exporter = new Exporter()) {
            exporter.metrics.set(SAMPLE + "hyperraft_raft_nan{cluster_id=\"cluster\",node_id=\"node\"} NaN\n");
            NodeTelemetry result = exporter.source().read(NODE);
            assertEquals(NodeTelemetry.Availability.AVAILABLE, result.availability());
            assertEquals(ObservationHealth.HEALTHY, result.health());
            assertEquals(3, result.groups().getFirst().commitIndex());
            assertEquals("NaN", result.metrics().get(1).value());
            assertEquals(NodeTelemetry.Availability.NOT_CONFIGURED,
                    exporter.source().read(new NodeId("other")).availability());
        }
    }

    @Test
    void rejectsWrongIdentitiesMalformedDataRedirectsAndOversizedResponses() throws Exception {
        try (Exporter exporter = new Exporter()) {
            for (String invalid : List.of("", "null", "{}", "broken", DIAGNOSTICS.replace("cluster", "wrong"),
                    DIAGNOSTICS.replace("\"term\":2", "\"term\":-1"))) {
                exporter.diagnostics.set(invalid);
                assertEquals(NodeTelemetry.Availability.INVALID_RESPONSE, exporter.source().read(NODE).availability(), invalid);
            }
            exporter.diagnostics.set(DIAGNOSTICS);
            exporter.metrics.set(SAMPLE.replace("node_id=\"node\"", "node_id=\"other\""));
            assertEquals(NodeTelemetry.Availability.INVALID_RESPONSE, exporter.source().read(NODE).availability());
            exporter.metrics.set(SAMPLE);
            exporter.responseCode.set(302);
            assertEquals(NodeTelemetry.Availability.UNAVAILABLE, exporter.source().read(NODE).availability());
            exporter.responseCode.set(200);
            exporter.diagnostics.set("x".repeat(HttpNodeTelemetrySource.MAX_BYTES + 1));
            assertEquals(NodeTelemetry.Availability.TOO_LARGE, exporter.source().read(NODE).availability());
        }
        for (String uri : List.of("file:///tmp/data", "http://user:secret@localhost", "http://localhost/path",
                "http://localhost/?target=x", "http://localhost/#fragment")) {
            assertThrows(IllegalArgumentException.class,
                    () -> new HttpNodeTelemetrySource(CLUSTER, Map.of(NODE, URI.create(uri))));
        }
    }

    @Test
    void slowExporterConsumesOnlyTheProbeBudget() throws Exception {
        try (Exporter exporter = new Exporter()) {
            exporter.delayMillis.set(4000);
            long started = System.nanoTime();
            assertEquals(NodeTelemetry.Availability.UNAVAILABLE, exporter.source().read(NODE).availability());
            assertTrue(java.time.Duration.ofNanos(System.nanoTime() - started).toMillis() < 6000);
        }
    }

    @Test
    void scalarParserEnforcesLabelsBoundsAndReportsTruncation() {
        String bucket = "hyperraft_storage_latency_bucket{cluster_id=\"cluster\",node_id=\"node\",le=\"1\"} 2\n";
        var result = PrometheusSamples.parse(bucket + SAMPLE.repeat(2049), "cluster", "node");
        assertEquals(2048, result.metrics().size());
        assertTrue(result.truncated());
        assertTrue(result.metrics().stream().noneMatch(metric -> metric.name().endsWith("_bucket")));
        assertThrows(IllegalArgumentException.class,
                () -> PrometheusSamples.parse(SAMPLE.replace(" 4", " nope"), "cluster", "node"));
        assertThrows(IllegalArgumentException.class,
                () -> PrometheusSamples.parse(SAMPLE.replace("} 4", ",} 4"), "cluster", "node"));
        assertThrows(IllegalArgumentException.class,
                () -> PrometheusSamples.parse(SAMPLE.replace("} 4", "} 4 nope"), "cluster", "node"));
        String escaped = SAMPLE.replace("node_id=\"node\"", "node_id=\"node\",detail=\"a\\\"b\\\\c\\nd\"");
        assertEquals("a\"b\\c\nd", PrometheusSamples.parse(escaped, "cluster", "node")
                .metrics().getFirst().labels().get("detail"));
    }

    @Test
    void cacheCoalescesBoundsPendingAndRecentEntriesAndRetriesExpiredFailures() {
        AtomicInteger calls = new AtomicInteger();
        AtomicReference<NodeTelemetryCache> reference = new AtomicReference<>();
        NodeTelemetryCache cache = new NodeTelemetryCache(node -> {
            calls.incrementAndGet();
            assertEquals(NodeTelemetry.Availability.REFRESHING, reference.get().read(node).availability());
            return NodeTelemetry.unavailable(node.value(), NodeTelemetry.Availability.UNAVAILABLE);
        });
        reference.set(cache);
        cache.read(NODE);
        cache.read(NODE);
        assertEquals(1, calls.get());
        for (int i = 0; i < 16; i++) {
            cache.read(new NodeId("other-" + i));
        }
        cache.read(NODE);
        assertEquals(18, calls.get());

        AtomicInteger staleCalls = new AtomicInteger();
        NodeTelemetryCache expired = new NodeTelemetryCache(node -> {
            staleCalls.incrementAndGet();
            return new NodeTelemetry(node.value(), Instant.now().minusSeconds(10).toString(),
                    NodeTelemetry.Availability.UNAVAILABLE, ObservationHealth.UNKNOWN, List.of(), List.of(), false);
        });
        expired.read(NODE);
        expired.read(NODE);
        assertEquals(2, staleCalls.get());

        AtomicReference<NodeTelemetryCache> bounded = new AtomicReference<>();
        bounded.set(new NodeTelemetryCache(node -> bounded.get().read(
                new NodeId("n" + (Integer.parseInt(node.value().substring(1)) + 1)))));
        ControlFailure failure = assertThrows(ControlFailure.class, () -> bounded.get().read(new NodeId("n0")));
        assertEquals(ControlFailure.Code.BACKPRESSURE, failure.code());
        // Failed admission/probes release every pending slot.
        assertThrows(ControlFailure.class, () -> bounded.get().read(new NodeId("n0")));
    }

    private static final class Exporter implements AutoCloseable {
        private final HttpServer server;
        private final AtomicReference<String> diagnostics = new AtomicReference<>(DIAGNOSTICS);
        private final AtomicReference<String> metrics = new AtomicReference<>(SAMPLE);
        private final AtomicInteger responseCode = new AtomicInteger(200);
        private final AtomicInteger delayMillis = new AtomicInteger();

        private Exporter() throws Exception {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", exchange -> {
                try {
                    Thread.sleep(delayMillis.get());
                } catch (InterruptedException stopped) {
                    Thread.currentThread().interrupt();
                }
                byte[] body = (exchange.getRequestURI().getPath().equals("/diagnostics")
                        ? diagnostics.get() : metrics.get()).getBytes(StandardCharsets.UTF_8);
                try (exchange) {
                    exchange.getResponseHeaders().set("Location", "/diagnostics");
                    exchange.sendResponseHeaders(responseCode.get(), body.length == 0 ? -1 : body.length);
                    exchange.getResponseBody().write(body);
                }
            });
            server.start();
        }

        private HttpNodeTelemetrySource source() {
            return new HttpNodeTelemetrySource(CLUSTER, Map.of(NODE,
                    URI.create("http://127.0.0.1:" + server.getAddress().getPort())));
        }

        @Override
        public void close() {
            server.stop(0);
        }
    }
}

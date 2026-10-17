package io.hyperraft.integration;

import io.hyperraft.client.HyperRaftClient;
import io.hyperraft.core.query.ReadConsistency;
import io.hyperraft.runtime.config.ElectionConfig;
import io.hyperraft.transport.aeron.config.AeronTransportConfig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Exercises exported observations against a real three-node Aeron cluster.
 */
class ObservabilityAeronAcceptanceTest {
    private static final ElectionConfig TIMING = new ElectionConfig(
            Duration.ofMillis(350), Duration.ofMillis(700), Duration.ofMillis(80));

    @Test
    void leaderWriteAndAeronTrafficReachTheExporter(@TempDir Path root) throws Exception {
        try (ClusterHarness cluster = ClusterHarness.observed(root, 3, TIMING);
             HttpClient client = HttpClient.newHttpClient()) {
            cluster.startAll();
            cluster.await(() -> cluster.leaderIndex() >= 0, Duration.ofSeconds(12));
            int leader = cluster.leaderIndex();
            var server = cluster.server(leader);
            assertNotNull(server.metricsAddress());
            long index = server.replica().append("observed".getBytes(StandardCharsets.UTF_8))
                    .get(10, TimeUnit.SECONDS).index();
            cluster.await(() -> server.view().commitIndex() >= index,
                    Duration.ofSeconds(12));
            long confirmed = server.replica().readIndex(
                    System.nanoTime() + Duration.ofSeconds(5).toNanos())
                    .get(6, TimeUnit.SECONDS);
            assertTrue(confirmed >= index);
            cluster.await(() -> {
                try {
                    String metrics = scrape(client, server.metricsAddress().getPort());
                    return positive(metrics, "hyperraft_aeron_bytes_sent_total")
                            && positive(metrics, "hyperraft_storage_append_entries_total")
                            && positive(metrics, "hyperraft_storage_force_total")
                            && positive(metrics, "hyperraft_transport_messages_total")
                            && positive(metrics, "hyperraft_transport_bytes_total");
                } catch (Exception unavailable) {
                    return false;
                }
            }, Duration.ofSeconds(8));
            String metrics = scrape(client, server.metricsAddress().getPort());
            assertTrue(positive(metrics, "hyperraft_raft_elections_total"), metrics);
            boolean votesObserved = false;
            for (int node = 0; node < 3; node++) {
                if (node != leader) {
                    votesObserved |= positive(scrape(client,
                            cluster.server(node).metricsAddress().getPort()),
                            "hyperraft_raft_vote_requests_total");
                }
            }
            assertTrue(votesObserved, "no follower exported a completed vote reply");
            assertTrue(metrics.contains("hyperraft_raft_term{cluster_id=\"integration-cluster\""), metrics);
            assertTrue(metrics.contains("group_id=\"election-group\""), metrics);
            assertTrue(positive(metrics, "hyperraft_aeron_bytes_received_total"), metrics);
            assertTrue(metrics.contains("hyperraft_transport_messages_total{cluster_id="), metrics);
            assertTrue(metrics.contains("message_type=\"REPLICATION\""), metrics);
            assertTrue(positive(metrics, "hyperraft_read_index_requests_total"), metrics);
            assertTrue(positive(metrics, "hyperraft_replication_messages_total"), metrics);
            assertTrue(positive(metrics, "hyperraft_replication_entries_total"), metrics);
            assertTrue(metrics.contains("hyperraft_storage_force_duration_seconds_bucket"), metrics);
            assertTrue(metrics.contains("hyperraft_runtime_queue_capacity{cluster_id="), metrics);
            assertTrue(metrics.contains("queue=\"protocol_worker\""), metrics);
            assertTrue(metrics.contains("queue=\"state_worker\""), metrics);
            assertTrue(metrics.contains("queue=\"state_work\""), metrics);
            assertTrue(metrics.contains("queue=\"read_pending\""), metrics);
            assertTrue(metrics.contains("queue=\"peer_outbound\""), metrics);
            assertTrue(metrics.contains("queue=\"snapshot_worker\""), metrics);
            assertTrue(metrics.contains("queue=\"admin_worker\""), metrics);
            assertTrue(metrics.contains("hyperraft_runtime_agent_cycle_max_seconds{"), metrics);
            assertTrue(get(client, server.metricsAddress().getPort(), "/diagnostics")
                    .body().contains("\"groupId\":\"election-group\""));
            assertTrue(get(client, server.metricsAddress().getPort(), "/health")
                    .body().contains("\"health\""));
            cluster.stop(leader);
            cluster.await(() -> cluster.leaderIndex() >= 0
                    && cluster.leaderIndex() != leader, Duration.ofSeconds(12));
            String replacement = scrape(client,
                    cluster.server(cluster.leaderIndex()).metricsAddress().getPort());
            assertTrue(positive(replacement, "hyperraft_raft_elections_total"), replacement);
        }
    }

    @Test
    void snapshotCaptureAndRestartRecoveryAreObserved(@TempDir Path root) throws Exception {
        try (ClusterHarness cluster = ClusterHarness.observedTyped(root, 3, TIMING);
             HttpClient client = HttpClient.newHttpClient()) {
            cluster.startAll();
            cluster.await(() -> cluster.leaderIndex() >= 0, Duration.ofSeconds(12));
            int leader = cluster.leaderIndex();
            var server = cluster.server(leader);
            cluster.await(() -> server.view().commitIndex() > 0,
                    Duration.ofSeconds(12));
            long written;
            try (HyperRaftClient raftClient = HyperRaftClient.builder()
                    .clusterId(ClusterHarness.CLUSTER)
                    .discovery(cluster.discovery())
                    .transport(new AeronTransportConfig(cluster.aeronDirectory(),
                            2001, 2048, 2000, false))
                    .bootstrapNodes(List.of(cluster.id(leader)))
                    .build()) {
                raftClient.execute(ClusterHarness.GROUP,
                        new CounterStateMachine.Add(3))
                        .toCompletableFuture().get(10, TimeUnit.SECONDS);
                written = server.applyView(ClusterHarness.GROUP).appliedIndex();
                assertEquals(3L, raftClient.query(ClusterHarness.GROUP,
                        new CounterStateMachine.Value(), ReadConsistency.LINEARIZABLE)
                        .toCompletableFuture().get(10, TimeUnit.SECONDS));
            }
            cluster.await(() -> server.applyView(ClusterHarness.GROUP).appliedIndex() >= written,
                    Duration.ofSeconds(12));
            var descriptor = server.captureSnapshot(ClusterHarness.GROUP)
                    .get(10, TimeUnit.SECONDS);
            assertTrue(descriptor.snapshot().lastIncludedIndex() > 0);
            String before = scrape(client, server.metricsAddress().getPort());
            assertTrue(positive(before, "hyperraft_snapshot_operations_total"), before);
            assertTrue(positive(before, "hyperraft_snapshot_last_capture_size_bytes"), before);
            assertTrue(positive(before, "hyperraft_state_applied_entries_total"), before);
            assertTrue(before.contains("hyperraft_state_query_duration_seconds_bucket"), before);
            assertTrue(positive(before, "hyperraft_client_requests_total"), before);
            assertTrue(before.contains("hyperraft_client_request_duration_seconds_bucket"), before);
            cluster.stop(leader);
            cluster.start(leader);
            String after = scrape(client, cluster.server(leader).metricsAddress().getPort());
            assertTrue(positive(after, "hyperraft_recovery_operations_total"), after);
        }
    }

    private static String scrape(HttpClient client, int port) throws Exception {
        HttpResponse<String> response = get(client, port, "/metrics");
        assertEquals(200, response.statusCode());
        return response.body();
    }

    private static HttpResponse<String> get(HttpClient client, int port, String path)
            throws Exception {
        HttpRequest request = HttpRequest.newBuilder(
                URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(2)).GET().build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private static boolean positive(String metrics, String name) {
        for (String line : metrics.split("\\n")) {
            if (line.startsWith(name + "{") || line.startsWith(name + " ")) {
                String value = line.substring(line.lastIndexOf(' ') + 1).trim();
                if (Double.parseDouble(value) > 0) {
                    return true;
                }
            }
        }
        return false;
    }
}

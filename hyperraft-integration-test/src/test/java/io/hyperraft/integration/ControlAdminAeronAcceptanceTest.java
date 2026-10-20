package io.hyperraft.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.hyperraft.client.admin.ControlClient;
import io.hyperraft.control.api.AdminApiHandler;
import io.hyperraft.control.api.InventoryApi;
import io.hyperraft.control.api.ReplicaStateApi;
import io.hyperraft.control.observation.ControlReadModel;
import io.hyperraft.control.observation.ClientInventorySource;
import io.hyperraft.control.observation.HttpNodeTelemetrySource;
import io.hyperraft.control.observation.NodeTelemetryCache;
import java.util.HashMap;
import io.hyperraft.control.api.ApiKeyAuthenticator;
import io.hyperraft.control.api.ControlApiServices;
import io.hyperraft.control.api.ControlHttpsServer;
import io.hyperraft.control.cluster.ControlInventory;
import io.hyperraft.control.cluster.PlacementControl;
import io.hyperraft.control.cluster.RebalanceControl;
import io.hyperraft.control.group.ClientGroupAdministration;
import io.hyperraft.control.group.GroupControl;
import io.hyperraft.control.group.SnapshotControl;
import io.hyperraft.control.node.FileNodeIntentStore;
import io.hyperraft.control.node.NodeDrainControl;
import io.hyperraft.control.operation.FileOperationAdmissionStore;
import io.hyperraft.control.operation.OperationCoordinator;
import io.hyperraft.control.rebalance.RebalanceClientAdministration;
import io.hyperraft.control.rebalance.RebalanceExecutionPolicy;
import io.hyperraft.control.rebalance.RebalanceExecutor;
import io.hyperraft.control.security.AuthorizationPolicy;
import io.hyperraft.control.security.ControlPrincipal;
import io.hyperraft.control.security.ControlResource;
import io.hyperraft.control.security.Role;
import io.hyperraft.control.security.RoleAssignment;
import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.runtime.config.ElectionConfig;
import io.hyperraft.transport.aeron.config.AeronTransportConfig;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.nio.file.Files;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Exercises the production TLS Admin listener over real Aeron Client and Servers.
 *
 * <p>The explicit operationsAcceptance task additionally routes every operation
 * through the built MGT proxy. Both modes verify node-local observation output;
 * no certificate verification is disabled and no production fault hook is used.
 */
final class ControlAdminAeronAcceptanceTest {
    private static final String KEY = "a".repeat(40);
    private static final GroupId OTHER = new GroupId("control-other");
    private static final ElectionConfig ELECTION = new ElectionConfig(
            Duration.ofMillis(300), Duration.ofMillis(600), Duration.ofMillis(70));
    private final ObjectMapper json = new ObjectMapper();

    @TempDir
    Path temporary;

    @Test
    void adminApiOrchestratesRealClusterThroughAeron() throws Exception {
        TestTlsIdentity identity = TestTlsIdentity.create(temporary);
        try (ClusterHarness cluster = ClusterHarness.observedTypedWithLearnersAndHosting(
                temporary, 6, 3, ELECTION, List.of(ClusterHarness.GROUP, OTHER),
                (node, group) -> new CounterStateMachine(),
                (node, group) -> !node.equals(new NodeId("node-6"))
                        || group.equals(OTHER))) {
            cluster.startAll();
            cluster.await(() -> cluster.leaderIndex(ClusterHarness.GROUP) >= 0,
                    Duration.ofSeconds(20));
            try (ReservedEndpoints endpoints = new ReservedEndpoints()) {
                NodeId controlId = new NodeId("control-admin-api");
                Endpoint reply = new Endpoint("127.0.0.1", endpoints.reserve(controlId));
                endpoints.release(controlId);
                try (ControlClient client = new ControlClient(ClusterHarness.CLUSTER,
                        cluster.discovery().registry(), new AeronTransportConfig(
                                cluster.aeronDirectory(), 2001, 2048, 2000, false),
                        reply, 256);
                     FileNodeIntentStore intents = new FileNodeIntentStore(
                             temporary.resolve("control-metadata"),
                             ClusterHarness.CLUSTER,
                             cluster.discovery().registry().clusterNodes()
                                     .get(ClusterHarness.CLUSTER));
                     OperationCoordinator operations = new OperationCoordinator(
                             new AuthorizationPolicy(), ignored -> {}, 1, 2, 8,
                             new FileOperationAdmissionStore(
                                     temporary.resolve("control-metadata"),
                                     ClusterHarness.CLUSTER, 8));
                     RebalanceExecutor executor = new RebalanceExecutor(
                             new RebalanceClientAdministration(client,
                                     Duration.ofSeconds(5)),
                             new RebalanceExecutionPolicy(1, 1,
                                     Duration.ofMillis(10), Duration.ofSeconds(10),
                                     Duration.ofSeconds(20), Duration.ofSeconds(10),
                                     Duration.ofSeconds(30)))) {
                    ClientGroupAdministration administration =
                            new ClientGroupAdministration(client, Duration.ofSeconds(5));
                    awaitAdminReady(client);
                    AuthorizationPolicy authorization = new AuthorizationPolicy();
                    ControlInventory inventory = new ControlInventory(
                            ClusterHarness.CLUSTER, cluster.discovery().registry(),
                            Set.of(ClusterHarness.GROUP, OTHER), administration, intents,
                            true);
                    PlacementControl placement = new PlacementControl(inventory,
                            authorization);
                    RebalanceControl rebalance = new RebalanceControl(inventory,
                            placement, executor, operations, authorization,
                            Duration.ofSeconds(90));
                    ControlApiServices services = new ControlApiServices(inventory,
                            new GroupControl(ClusterHarness.CLUSTER, authorization,
                                    operations, administration, Duration.ofSeconds(10)),
                            new SnapshotControl(ClusterHarness.CLUSTER,
                                    authorization, operations, administration),
                            placement, rebalance,
                            new NodeDrainControl(inventory, administration,
                                    rebalance, operations, authorization),
                            operations, authorization);
                    ControlPrincipal admin = new ControlPrincipal("admin", Set.of(
                            new RoleAssignment(Role.ADMIN, new ControlResource.Cluster(
                                    ClusterHarness.CLUSTER))));
                    Map<NodeId, URI> exporterOrigins = new HashMap<>();
                    for (int node = 0; node < 6; node++) {
                        exporterOrigins.put(cluster.id(node), URI.create("http://127.0.0.1:"
                                + cluster.server(node).metricsAddress().getPort()));
                    }
                    NodeTelemetryCache telemetry = new NodeTelemetryCache(
                            new HttpNodeTelemetrySource(ClusterHarness.CLUSTER, exporterOrigins)::read);
                    try (ControlReadModel reads = new ControlReadModel(inventory,
                            new ClientInventorySource(client, Duration.ofSeconds(5)));
                         ControlHttpsServer server = new ControlHttpsServer(
                            new InetSocketAddress("127.0.0.1", 0), identity.context(),
                            new AdminApiHandler(services,
                                    new ApiKeyAuthenticator(Map.of(KEY, admin)),
                                    new InventoryApi(reads, authorization, ClusterHarness.CLUSTER, telemetry),
                                    new ReplicaStateApi(reads, authorization, ClusterHarness.CLUSTER)), 2, 32)) {
                        server.start();
                        URI direct = URI.create("https://127.0.0.1:" + server.address().getPort());
                        try (HttpClient http = HttpClient.newBuilder()
                                .sslContext(identity.context()).build();
                             MgtAcceptanceProxy proxy = proxy(direct, identity)) {
                            assertEquals(401, http.send(HttpRequest.newBuilder(
                                    direct.resolve("/api/v1/health")).timeout(Duration.ofSeconds(5))
                                    .GET().build(), HttpResponse.BodyHandlers.ofString()).statusCode());
                            URI base = (proxy == null ? direct : proxy.origin()).resolve("/api/v1/");
                            if (proxy != null) {
                                var page = http.send(HttpRequest.newBuilder(proxy.origin()
                                        .resolve("/groups/" + ClusterHarness.GROUP.value()))
                                        .timeout(Duration.ofSeconds(5)).GET().build(),
                                        HttpResponse.BodyHandlers.ofString());
                                assertEquals(200, page.statusCode());
                                assertTrue(page.body().contains("HyperRaft MGT"));
                            }
                            JsonNode group = call(http, base, "GET", "groups/"
                                    + ClusterHarness.GROUP.value(), null);
                            assertEquals(ClusterHarness.GROUP.value(),
                                    group.path("groupId").asText());
                            assertTrue(group.path("term").asLong() > 0);
                            assertEquals(3, group.path("voters").size());
                            assertEquals(2, call(http, base, "GET", "cluster", null)
                                    .path("groupCount").asInt());
                            assertEquals(2, call(http, base, "GET", "placement/preview",
                                    null).path("groupCount").asInt());
                            JsonNode summary = awaitInventory(http, base, true);
                            JsonNode replicaState = call(http, base, "GET", "groups/"
                                    + ClusterHarness.GROUP.value() + "/state", null);
                            assertEquals(1, replicaState.path("schemaVersion").asInt());
                            assertEquals(5, replicaState.path("total").asInt(), replicaState.toString());
                            assertTrue(replicaState.path("replicas").toString().contains("\"LEARNER\""));
                            assertTrue(replicaState.path("replicas").toString().contains("\"LEADER\""));
                            for (JsonNode row : replicaState.path("replicas")) {
                                assertTrue(row.path("term").isTextual());
                                assertTrue(row.path("sampleRevision").isTextual());
                                assertTrue(row.path("sourceAgeMillis").asLong() < 30_000);
                            }
                            assertEquals(2, summary.path("leaderCount").asInt());
                            assertEquals(6, summary.path("voterCount").asInt());
                            JsonNode page = call(http, base, "GET",
                                    "inventory/groups?sortField=groupId&sortOrder=desc&offset=1&limit=1", null);
                            assertEquals(2, page.path("total").asInt());
                            assertEquals(1, page.path("items").size());
                            JsonNode nodeSummary = call(http, base, "GET", "inventory/nodes/node-1", null);
                            assertEquals("HEALTHY", nodeSummary.path("node").path("health").asText());
                            assertTrue(nodeSummary.path("countsComplete").asBoolean());
                            JsonNode storage = call(http, base, "GET",
                                    "inventory/nodes/node-1/telemetry?section=metrics&prefix=storage&limit=100", null);
                            assertEquals("AVAILABLE", storage.path("availability").asText(), storage.toString());
                            assertTrue(storage.path("total").asInt() > 0);
                            assertTrue(storage.path("metrics").toString().contains("hyperraft_storage_segments"));
                            NodeId targetLeader = new NodeId(group.path("leader").asText()
                                    .equals("node-1") ? "node-2" : "node-1");
                            int oldLeader = cluster.leaderIndex(ClusterHarness.GROUP);
                            cluster.await(() -> {
                                var leaderReplica = cluster.server(oldLeader)
                                        .replica(ClusterHarness.GROUP);
                                var progress = leaderReplica.progress(targetLeader);
                                return progress != null && progress.matchIndex()
                                        >= leaderReplica.view().commitIndex();
                            }, Duration.ofSeconds(20));
                            JsonNode leadership = call(http, base, "POST", "groups/"
                                    + ClusterHarness.GROUP.value() + "/leadership",
                                    "transfer-1", "{\"target\":\""
                                            + targetLeader.value() + "\"}");
                            awaitSucceeded(http, base,
                                    leadership.path("operationId").asText(), 20);
                            assertEquals(targetLeader.value(), call(http, base, "GET",
                                    "groups/" + ClusterHarness.GROUP.value(), null)
                                    .path("leader").asText());

                            JsonNode removed = call(http, base, "POST", "groups/"
                                    + ClusterHarness.GROUP.value() + "/membership",
                                    "remove-learner-1",
                                    "{\"action\":\"REMOVE_LEARNER\",\"target\":\"node-5\"}");
                            awaitSucceeded(http, base,
                                    removed.path("operationId").asText(), 20);
                            JsonNode added = call(http, base, "POST", "groups/"
                                    + ClusterHarness.GROUP.value() + "/membership",
                                    "add-learner-1",
                                    "{\"action\":\"ADD_LEARNER\",\"target\":\"node-5\"}");
                            awaitSucceeded(http, base,
                                    added.path("operationId").asText(), 20);

                            JsonNode accepted = call(http, base, "POST", "groups/"
                                    + ClusterHarness.GROUP.value() + "/snapshots", "capture-1");
                            awaitSucceeded(http, base,
                                    accepted.path("operationId").asText(), 20);
                            assertTrue(call(http, base, "GET", "groups/"
                                    + ClusterHarness.GROUP.value() + "/snapshots", null)
                                    .path("present").asBoolean());

                            NodeId drained = new NodeId("node-5");
                            JsonNode drain = call(http, base, "POST", "nodes/"
                                    + drained.value() + "/drain", "drain-1");
                            awaitSucceeded(http, base,
                                    drain.path("operationId").asText(), 100);
                            assertTrue(intents.drainingNodes().contains(drained));
                            assertTrue(administration.observe(ClusterHarness.GROUP)
                                    .hostedNodes().stream().noneMatch(drained::equals));
                            assertTrue(administration.observe(OTHER)
                                    .hostedNodes().stream().noneMatch(drained::equals));
                            assertEquals("DRAINING", call(http, base, "GET",
                                    "nodes/" + drained.value(), null)
                                    .path("operationalState").asText());
                            JsonNode rebalanceAccepted = call(http, base, "POST", "groups/"
                                    + ClusterHarness.GROUP.value() + "/rebalance",
                                    "rebalance-1");
                            awaitSucceeded(http, base,
                                    rebalanceAccepted.path("operationId").asText(), 20);
                            JsonNode events = call(http, base, "GET", "operations/"
                                    + drain.path("operationId").asText() + "/events", null);
                            assertTrue(events.path("events").toString().contains("REBALANCE_PHASE"));
                            assertEquals("SUCCEEDED", events.path("events")
                                    .get(events.path("events").size() - 1).path("status").asText());
                            verifyObservations(http, cluster);
                            cluster.stop(5);
                            JsonNode partial = awaitInventory(http, base, false);
                            assertTrue(partial.path("voterCount").isNull());
                            assertEquals("UNKNOWN", partial.path("health").asText());
                            cluster.start(5);
                            awaitInventory(http, base, true);
                            browserReview(proxy, leadership.path("operationId").asText(),
                                    drain.path("operationId").asText());
                        }
                    }
                }
            }
        }
    }

    private JsonNode awaitInventory(HttpClient http, URI base, boolean complete) throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(40).toNanos();
        JsonNode summary;
        do {
            summary = call(http, base, "GET", "inventory/summary", null);
            if (summary.path("countsComplete").asBoolean() == complete) {
                return summary;
            }
            Thread.sleep(100);
        } while (System.nanoTime() < deadline);
        assertEquals(complete, summary.path("countsComplete").asBoolean(), summary.toString());
        return summary;
    }

    /**
     * Establishes real Admin readiness before exercising first-use HTTP semantics.
     */
    private static void awaitAdminReady(ControlClient client) throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
        Set<NodeId> ready = new java.util.HashSet<>();
        while (ready.size() < client.nodes().size() && System.nanoTime() < deadline) {
            for (NodeId node : client.nodes()) {
                if (ready.contains(node)) {
                    continue;
                }
                try {
                    var response = client.request(node, ClusterHarness.GROUP,
                            new io.hyperraft.transport.rpc.AdminCommand.Observe(),
                            Duration.ofSeconds(1)).get(2, java.util.concurrent.TimeUnit.SECONDS);
                    if (response.status() == io.hyperraft.transport.rpc.AdminStatus.SUCCESS) {
                        ready.add(node);
                    }
                } catch (java.util.concurrent.ExecutionException
                         | java.util.concurrent.TimeoutException unavailable) {
                    // Only startup reads are retried, inside the shared fixture deadline.
                }
            }
        }
        assertEquals(client.nodes(), ready, "Admin endpoints did not become ready");
    }

    /**
     * Keeps this isolated fixture alive for an explicitly requested browser review.
     *
     * <p>The opt-in hold is bounded and ends when the reviewer creates the release
     * marker. It exposes only local URLs and test operation IDs, never credentials.
     */
    private void browserReview(MgtAcceptanceProxy proxy, String leadership, String drain) throws Exception {
        int seconds = Integer.getInteger("hyperraft.mgt.browserSeconds", 0);
        if (proxy == null || seconds <= 0) {
            return;
        }
        Path directory = Files.createDirectories(Path.of(System.getProperty("hyperraft.acceptance.output")));
        Path release = directory.resolve("browser-release");
        Files.deleteIfExists(release);
        Files.writeString(directory.resolve("browser-ready.json"), json.writeValueAsString(Map.of(
                "origin", proxy.origin().toString(), "leadershipOperation", leadership,
                "drainOperation", drain)));
        long deadline = System.nanoTime() + Duration.ofSeconds(Math.min(seconds, 900)).toNanos();
        while (!Files.exists(release) && System.nanoTime() < deadline) {
            Thread.sleep(200);
        }
    }

    /**
     * Creates the optional process only for the separately requested stack acceptance task.
     */
    private MgtAcceptanceProxy proxy(URI control, TestTlsIdentity identity) throws Exception {
        String node = System.getProperty("hyperraft.mgt.node");
        return node == null ? null : MgtAcceptanceProxy.start(Path.of(node),
                Path.of(System.getProperty("hyperraft.mgt.root")), control,
                identity.certificate(), KEY, temporary.resolve("mgt.log"));
    }

    /**
     * Verifies that successful management effects reach the actual scrape endpoints.
     */
    private void verifyObservations(HttpClient http, ClusterHarness cluster) throws Exception {
        double snapshots = 0;
        for (int node = 0; node < 6; node++) {
            URI exporter = URI.create("http://127.0.0.1:"
                    + cluster.server(node).metricsAddress().getPort());
            var response = http.send(HttpRequest.newBuilder(exporter.resolve("/metrics"))
                    .timeout(Duration.ofSeconds(5)).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, response.statusCode());
            String metrics = response.body();
            assertTrue(metrics.contains("hyperraft_runtime_queue_capacity{"));
            assertEquals(!cluster.id(node).equals(new NodeId("node-5")),
                    metrics.contains("hyperraft_raft_term{"),
                    "drained node withdraws Group gauges; hosted nodes retain them");
            for (String line : metrics.split("\\n")) {
                if (line.startsWith("hyperraft_snapshot_operations_total{")
                        && line.contains("result=\"SUCCESS\"")) {
                    snapshots += Double.parseDouble(line.substring(line.lastIndexOf(' ') + 1));
                }
            }
            String output = System.getProperty("hyperraft.acceptance.output");
            if (output != null) {
                Path directory = Files.createDirectories(Path.of(output));
                Files.writeString(directory.resolve("node-" + node + ".prom"), metrics);
            }
        }
        assertTrue(snapshots > 0, "Control snapshot success must be visible at a Server exporter");
    }

    private JsonNode call(HttpClient http, URI base, String method,
                          String path, String key) throws Exception {
        return call(http, base, method, path, key, null);
    }

    private JsonNode call(HttpClient http, URI base, String method,
                          String path, String key, String body) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(base.resolve(path))
                .header("Authorization", "Bearer " + KEY)
                .timeout(Duration.ofSeconds(10));
        if (key != null) {
            request.header("Idempotency-Key", key);
        }
        if (body != null) {
            request.header("Content-Type", "application/json");
        }
        HttpResponse<String> response = http.send(request.method(method,
                body == null ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(body)).build(),
                HttpResponse.BodyHandlers.ofString());
        assertTrue(response.statusCode() >= 200 && response.statusCode() < 300,
                response.body());
        return json.readTree(response.body());
    }

    private JsonNode awaitSucceeded(HttpClient http, URI base, String operationId,
                                    int seconds) throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(seconds).toNanos();
        JsonNode state;
        do {
            state = call(http, base, "GET", "operations/" + operationId, null);
            if (state.path("status").asText().equals("SUCCEEDED")) {
                return state;
            }
            if (Set.of("FAILED", "CANCELLED", "INDETERMINATE")
                    .contains(state.path("status").asText())) {
                break;
            }
            Thread.sleep(25);
        } while (System.nanoTime() < deadline);
        assertEquals("SUCCEEDED", state.path("status").asText(), state.toString());
        return state;
    }
}

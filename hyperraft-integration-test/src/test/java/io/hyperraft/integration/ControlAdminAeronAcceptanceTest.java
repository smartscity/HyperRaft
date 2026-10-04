package io.hyperraft.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import io.hyperraft.client.admin.ControlClient;
import io.hyperraft.control.api.AdminApiHandler;
import io.hyperraft.control.api.ApiKeyAuthenticator;
import io.hyperraft.control.api.ControlApiServices;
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
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Exercises the Admin HTTP adapter over real Aeron Client and Servers.
 *
 * <p>The test binds loopback HTTP only to avoid a test certificate; production
 * listener construction accepts only HTTPS and a supplied TLS identity.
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
        try (ClusterHarness cluster = ClusterHarness.typedWithLearnersAndHosting(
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
                    HttpServer server = HttpServer.create(
                            new InetSocketAddress("127.0.0.1", 0), 8);
                    server.createContext("/api/v1/", new AdminApiHandler(services,
                            new ApiKeyAuthenticator(Map.of(KEY, admin))));
                    server.start();
                    try (HttpClient http = HttpClient.newHttpClient()) {
                        URI base = URI.create("http://127.0.0.1:"
                                + server.getAddress().getPort() + "/api/v1/");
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
                    } finally {
                        server.stop(0);
                    }
                }
            }
        }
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

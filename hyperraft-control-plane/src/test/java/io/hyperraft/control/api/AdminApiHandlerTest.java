package io.hyperraft.control.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import io.hyperraft.control.cluster.ControlInventory;
import io.hyperraft.control.observation.ControlReadModel;
import io.hyperraft.control.observation.ObservedGroup;
import io.hyperraft.control.observation.NodeTelemetry;
import io.hyperraft.control.observation.NodeTelemetryCache;
import java.time.Instant;
import java.util.List;
import io.hyperraft.control.cluster.PlacementControl;
import io.hyperraft.control.cluster.RebalanceControl;
import io.hyperraft.control.group.GroupAdministration;
import io.hyperraft.control.group.GroupControl;
import io.hyperraft.control.group.SnapshotControl;
import io.hyperraft.control.group.SnapshotView;
import io.hyperraft.control.node.NodeDrainControl;
import io.hyperraft.control.node.NodeIntentStore;
import io.hyperraft.control.operation.OperationCoordinator;
import io.hyperraft.control.placement.NodePlacementState;
import io.hyperraft.control.rebalance.RebalanceAdministration;
import io.hyperraft.control.rebalance.RebalanceExecutionPolicy;
import io.hyperraft.control.rebalance.RebalanceExecutor;
import io.hyperraft.control.rebalance.RebalanceObservation;
import io.hyperraft.control.rebalance.ReplicaObservation;
import io.hyperraft.control.security.AuthorizationPolicy;
import io.hyperraft.control.security.ControlPrincipal;
import io.hyperraft.control.security.ControlResource;
import io.hyperraft.control.security.Role;
import io.hyperraft.control.security.RoleAssignment;
import io.hyperraft.core.cluster.Node;
import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.membership.model.GroupMembership;
import io.hyperraft.core.membership.model.GroupMembershipConfig;
import io.hyperraft.discovery.Registry;
import io.hyperraft.transport.rpc.AdminCommand;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AdminApiHandlerTest {
    private static final ClusterId CLUSTER = new ClusterId("cluster");
    private static final GroupId GROUP = new GroupId("group");
    private static final String VIEWER_KEY = "v".repeat(40);
    private static final String ADMIN_KEY = "a".repeat(40);
    private final ObjectMapper json = new ObjectMapper();

    @Test
    void legacyRejectionConsumesTheCompleteRequestBeforePublishingResponse() throws Exception {
        try (Fixture fixture = new Fixture();
             var socket = new java.net.Socket("127.0.0.1", fixture.server.getAddress().getPort())) {
            socket.setSoTimeout(250);
            var output = socket.getOutputStream();
            output.write(("POST /api/v1/groups/group/leadership HTTP/1.1\r\n"
                    + "Host: localhost\r\nAuthorization: Bearer " + ADMIN_KEY + "\r\n"
                    + "Content-Length: 2\r\nConnection: close\r\n\r\n{")
                    .getBytes(java.nio.charset.StandardCharsets.US_ASCII));
            output.flush();
            assertThrows(java.net.SocketTimeoutException.class, () -> socket.getInputStream().read(),
                    "final rejection must wait for the complete bounded request body");
            output.write('}');
            output.flush();
            socket.setSoTimeout(5000);
            String response = new String(socket.getInputStream().readAllBytes(),
                    java.nio.charset.StandardCharsets.UTF_8);
            assertTrue(response.startsWith("HTTP/1.1 409"), response);
            assertTrue(response.contains("TRANSFER_API_UPGRADE_REQUIRED"), response);
        }
    }

    @Test
    void authenticationReadContractAndTypedErrors() throws Exception {
        try (Fixture fixture = new Fixture()) {
            var missing = fixture.call("GET", "/api/v1/cluster", null, null, null);
            assertEquals(401, missing.statusCode());
            assertEquals("UNAUTHENTICATED", parsed(missing).path("code").asText());
            var cluster = fixture.call("GET", "/api/v1/cluster",
                    VIEWER_KEY, null, null);
            assertEquals(200, cluster.statusCode());
            assertEquals("cluster", parsed(cluster).path("clusterId").asText());
            JsonNode nodes = parsed(fixture.call("GET",
                    "/api/v1/nodes?offset=1&limit=2", VIEWER_KEY, null, null));
            assertEquals(6, nodes.path("total").asInt());
            assertEquals(2, nodes.path("items").size());
            var group = fixture.call("GET", "/api/v1/groups/group",
                    VIEWER_KEY, null, null);
            assertEquals(200, group.statusCode());
            assertEquals(3, parsed(group).path("voters").size());
            assertEquals(6, parsed(fixture.call("GET",
                    "/api/v1/diagnostics/groups/group", VIEWER_KEY,
                    null, null)).path("replicas").size());
            var unknown = fixture.call("GET", "/api/v1/groups/absent",
                    VIEWER_KEY, null, null);
            assertEquals(404, unknown.statusCode());
            assertEquals("NOT_FOUND", parsed(unknown).path("code").asText());
            assertFalse(unknown.body().contains("Exception"));
            assertEquals(400, fixture.call("GET",
                    "/api/v1/nodes?limit=100000", VIEWER_KEY, null, null).statusCode());
            JsonNode preview = parsed(fixture.call("GET",
                    "/api/v1/placement/preview?groupId=group&offset=0&limit=1",
                    ADMIN_KEY, null, null));
            assertEquals(1, preview.path("total").asInt());
            assertEquals(1, preview.path("targets").size());
            assertEquals(0, parsed(fixture.call("GET",
                    "/api/v1/placement/preview?groupId=group&offset=1&limit=1",
                    ADMIN_KEY, null, null)).path("targets").size());
        }
    }

    @Test
    void snapshotMutationRequiresPermissionAndReusesOperationId() throws Exception {
        try (Fixture fixture = new Fixture()) {
            var denied = fixture.call("POST", "/api/v1/groups/group/snapshots",
                    VIEWER_KEY, "retry", null);
            assertEquals(403, denied.statusCode());
            assertEquals(0, fixture.captures.get());
            var first = fixture.call("POST", "/api/v1/groups/group/snapshots",
                    ADMIN_KEY, "retry", null);
            assertEquals(202, first.statusCode());
            String id = parsed(first).path("operationId").asText();
            assertFalse(id.isBlank());
            var repeated = fixture.call("POST", "/api/v1/groups/group/snapshots",
                    ADMIN_KEY, "retry", null);
            assertEquals(id, parsed(repeated).path("operationId").asText());
            long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
            JsonNode operation;
            do {
                operation = parsed(fixture.call("GET", "/api/v1/operations/" + id,
                        ADMIN_KEY, null, null));
                if (operation.path("status").asText().equals("SUCCEEDED")) {
                    break;
                }
                Thread.sleep(10);
            } while (System.nanoTime() < deadline);
            assertEquals("SUCCEEDED", operation.path("status").asText());
            assertEquals(1, fixture.captures.get());
            JsonNode events = parsed(fixture.call("GET", "/api/v1/operations/" + id + "/events",
                    ADMIN_KEY, null, null));
            assertEquals("SUBMITTED", events.path("events").get(0).path("kind").asText());
            assertEquals("SUCCEEDED", events.path("events").get(events.path("events").size() - 1).path("status").asText());
            assertEquals(403, fixture.call("GET", "/api/v1/operations/" + id + "/events",
                    "r".repeat(40), null, null).statusCode());
            JsonNode history = parsed(fixture.call("GET",
                    "/api/v1/operations?offset=0&limit=1",
                    ADMIN_KEY, null, null));
            assertEquals(1, history.path("total").asInt());
            assertEquals(1, history.path("items").size());
            assertEquals("true", String.valueOf(parsed(fixture.call("GET",
                    "/api/v1/groups/group/snapshots", VIEWER_KEY, null,
                    null)).path("present").asBoolean()));
        }
    }

    @Test
    void dashboardAssetsAreSameOriginAndHaveBrowserPolicy() throws Exception {
        try (Fixture fixture = new Fixture()) {
            var page = fixture.call("GET", "/dashboard", null, null, null);
            assertEquals(200, page.statusCode());
            assertTrue(page.body().contains("Control Plane"));
            assertTrue(page.headers().firstValue("Content-Security-Policy")
                    .orElseThrow().contains("connect-src 'self'"));
            var script = fixture.call("GET", "/dashboard/app.js", null, null, null);
            assertEquals(200, script.statusCode());
            assertTrue(script.body().contains("/api/v1/"));
            assertFalse(script.body().contains("Aeron"));
        }
    }

    @Test
    void replicaStateReadsAuthorizeAndPreserveUnknownEvidence() throws Exception {
        try (Fixture fixture = new Fixture()) {
            String path = "/api/v1/groups/group/state";
            assertEquals(401, fixture.call("GET", path, null, null, null).statusCode());
            assertEquals(403, fixture.call("GET", path, "r".repeat(40), null, null).statusCode());
            assertEquals(0, fixture.observations.get());
            var state = parsed(fixture.call("GET", path, VIEWER_KEY, null, null));
            assertEquals(1, state.path("schemaVersion").asInt());
            assertEquals(6, state.path("total").asInt());
            assertEquals("UNKNOWN", state.path("replicas").get(0).path("role").asText());
            assertTrue(state.path("replicas").get(0).path("term").isNull());
            assertEquals(409, fixture.call("GET", path + "?viewId=expired",
                    VIEWER_KEY, null, null).statusCode());
            assertEquals(400, fixture.call("GET", path + "?limit=101",
                    VIEWER_KEY, null, null).statusCode());
            assertEquals(404, fixture.call("GET", "/api/v1/groups/absent/state",
                    VIEWER_KEY, null, null).statusCode());
            var capabilities = parsed(fixture.call("GET", "/api/v1/capabilities",
                    VIEWER_KEY, null, null));
            assertEquals("SUPPORTED", capabilities.path("control").path("replica-state-v1").asText());
            assertEquals("UNSUPPORTED", capabilities.path("control").path("transfer-ticket-v1").asText());
            assertEquals(6, capabilities.path("nodes").size());
        }
    }

    @Test
    void inventoryReadsPreserveLegacyListsAndAuthorizeBeforeTelemetry() throws Exception {
        try (Fixture fixture = new Fixture()) {
            assertEquals(401, fixture.call("GET", "/api/v1/inventory/summary", null, null, null).statusCode());
            assertEquals(403, fixture.call("GET", "/api/v1/inventory/nodes/n1/telemetry",
                    "r".repeat(40), null, null).statusCode());
            assertEquals(0, fixture.probes.get());
            JsonNode summary = parsed(fixture.call("GET", "/api/v1/inventory/summary", VIEWER_KEY, null, null));
            assertEquals(6, summary.path("nodeCount").asInt());
            assertTrue(summary.path("voterCount").isNull());
            assertFalse(summary.path("countsComplete").asBoolean());
            JsonNode nodes = parsed(fixture.call("GET",
                    "/api/v1/inventory/nodes?search=n&sortField=nodeId&sortOrder=desc&offset=1&limit=2",
                    VIEWER_KEY, null, null));
            assertEquals(6, nodes.path("total").asInt());
            assertEquals("n5", nodes.path("items").get(0).path("nodeId").asText());
            JsonNode detail = parsed(fixture.call("GET", "/api/v1/inventory/nodes/n1",
                    VIEWER_KEY, null, null));
            assertEquals("n1", detail.path("node").path("nodeId").asText());
            assertTrue(detail.path("node").path("voterCount").isNull());
            assertEquals(403, fixture.call("GET", "/api/v1/inventory/nodes/n1",
                    "r".repeat(40), null, null).statusCode());
            JsonNode legacy = parsed(fixture.call("GET", "/api/v1/nodes", VIEWER_KEY, null, null));
            assertTrue(legacy.path("items").get(0).isTextual());
            assertEquals(400, fixture.call("GET", "/api/v1/inventory/groups?sortField=bogus",
                    VIEWER_KEY, null, null).statusCode());
            assertEquals(404, fixture.call("GET", "/api/v1/inventory/nodes/absent/telemetry",
                    VIEWER_KEY, null, null).statusCode());
            JsonNode telemetry = parsed(fixture.call("GET",
                    "/api/v1/inventory/nodes/n1/telemetry?section=metrics&prefix=queue&limit=1",
                    VIEWER_KEY, null, null));
            assertEquals("AVAILABLE", telemetry.path("availability").asText());
            assertEquals(1, telemetry.path("total").asInt());
            assertEquals("hyperraft_runtime_queue_capacity", telemetry.path("metrics").get(0).path("name").asText());
            assertEquals(400, fixture.call("GET", "/api/v1/inventory/nodes/n1/telemetry?url=http://localhost",
                    VIEWER_KEY, null, null).statusCode());
        }
    }

    /**
     * Early rejections must keep their original status even when the ignored body is invalid JSON.
     */
    @Test
    void legacyTransferAuthenticatesBeforeCheckingPermissionAndRejectingTheRoute() throws Exception {
        try (Fixture fixture = new Fixture()) {
            String path = "/api/v1/groups/group/leadership";
            var anonymous = fixture.call("POST", path, null, null, "{");
            assertRejection(anonymous, 401, "UNAUTHENTICATED");
            assertEquals("Bearer", anonymous.headers().firstValue("WWW-Authenticate").orElseThrow());
            assertRejection(fixture.call("POST", path, VIEWER_KEY, null, "{"),
                    403, "NOT_AUTHORIZED");
            assertRejection(fixture.call("POST", path, ADMIN_KEY, null, "{"),
                    409, "TRANSFER_API_UPGRADE_REQUIRED");
        }
    }

    /**
     * Exercises the handler's configured JSON mapper and verifies that invalid writes never enter the operation history.
     */
    @Test
    void malformedMembershipBodiesAndMissingKeysNeverAdmitWork() throws Exception {
        try (Fixture fixture = new Fixture()) {
            String path = "/api/v1/groups/group/membership";
            String valid = "{\"action\":\"ADD_LEARNER\",\"target\":\"n6\"}";
            String duplicate = "{\"action\":\"ADD_LEARNER\",\"target\":\"n5\",\"target\":\"n6\"}";
            for (String body : List.of(duplicate, valid + "{}", valid + " ".repeat(16 * 1024))) {
                assertRejection(fixture.call("POST", path, ADMIN_KEY, "membership", body),
                        400, "INVALID_REQUEST");
            }
            assertRejection(fixture.call("POST", path, ADMIN_KEY, null, valid),
                    400, "INVALID_REQUEST");
            var operations = fixture.call("GET", "/api/v1/operations", ADMIN_KEY, null, null);
            assertEquals(200, operations.statusCode());
            assertEquals(0, parsed(operations).path("total").asInt(-1));
            assertEquals(200, fixture.call("GET", "/api/v1/health", VIEWER_KEY, null, null).statusCode());
        }
    }

    /**
     * Separates routing failures, invalid filters and optional capabilities that were never assembled.
     */
    @Test
    void unmatchedRoutesInvalidQueriesAndUnavailableCapabilitiesKeepDistinctErrors() throws Exception {
        try (Fixture fixture = new Fixture()) {
            assertRejection(fixture.call("POST", "/api/v1/health", ADMIN_KEY, null, null),
                    404, "NOT_FOUND");
            assertRejection(fixture.call("POST", "/api/v1/groups/group/snapshots/extra", ADMIN_KEY, "key", null),
                    404, "NOT_FOUND");
            assertEquals(0, fixture.captures.get());
            for (String path : List.of("/api/v1/groups?limit=1&limit=2",
                    "/api/v1/operations?groupId=group&nodeId=n1")) {
                assertRejection(fixture.call("GET", path, ADMIN_KEY, null, null),
                        400, "INVALID_REQUEST");
            }
            String operation = "/api/v1/operations/00000000-0000-0000-0000-000000000001/";
            assertRejection(fixture.call("POST", operation + "unknown", ADMIN_KEY, null, "{"),
                    404, "NOT_FOUND");
            for (String path : List.of("/api/v1/groups/group/leadership-transfers", "/api/v1/rebalance/plans",
                    operation + "execute-transfer", operation + "leadership-recovery")) {
                assertRejection(fixture.call("POST", path, ADMIN_KEY, "key", "{"),
                        503, "CAPABILITY_NOT_AVAILABLE");
            }
        }
    }

    /**
     * A shortage of eligible Nodes produces a typed placement conflict without a partial plan.
     */
    @Test
    void placementShortageDoesNotExposeAnInternalErrorOrPartialTargets() throws Exception {
        try (Fixture fixture = new Fixture(Set.of(new NodeId("n5"), new NodeId("n6")))) {
            var response = fixture.call("GET", "/api/v1/placement/preview", ADMIN_KEY, null, null);
            assertRejection(response, 409, "PLACEMENT_INSUFFICIENT_ELIGIBLE_NODES");
            assertFalse(parsed(response).has("targets"));
        }
    }

    /**
     * Checks the common non-retryable error envelope produced at the public HTTP boundary.
     */
    private void assertRejection(HttpResponse<String> response, int status, String code) throws Exception {
        assertEquals(status, response.statusCode(), response.body());
        assertEquals("no-store", response.headers().firstValue("Cache-Control").orElseThrow());
        assertEquals("nosniff", response.headers().firstValue("X-Content-Type-Options").orElseThrow());
        var error = parsed(response);
        assertEquals(code, error.path("code").asText());
        assertEquals(code.replace('_', ' '), error.path("message").asText());
        assertTrue(error.path("resource").isNull());
        assertTrue(error.path("operationId").isNull());
        assertTrue(error.path("retryable").isBoolean());
        assertFalse(error.path("retryable").booleanValue());
    }

    private JsonNode parsed(HttpResponse<String> response) throws Exception {
        return json.readTree(response.body());
    }

    private static final class Fixture implements AutoCloseable {
        private final HttpServer server;
        private final OperationCoordinator operations;
        private final RebalanceExecutor rebalanceExecutor;
        private final HttpClient client = HttpClient.newHttpClient();
        private final AtomicInteger captures = new AtomicInteger();
        private final AtomicInteger probes = new AtomicInteger();
        private final AtomicInteger observations = new AtomicInteger();
        private final ControlReadModel reads;

        private Fixture() throws Exception {
            this(Set.of());
        }

        private Fixture(Set<NodeId> unavailable) throws Exception {
            Map<NodeId, Node> nodes = new HashMap<>();
            Map<NodeId, String> providers = new HashMap<>();
            for (int index = 1; index <= 6; index++) {
                NodeId id = new NodeId("n" + index);
                nodes.put(id, new Node(id,
                        new Endpoint("127.0.0.1", 20_000 + index)));
                providers.put(id, "aeron");
            }
            Registry registry = new Registry(Map.of(CLUSTER, nodes.keySet()),
                    nodes, providers);
            GroupAdministration administration = new GroupAdministration() {
                @Override
                public RebalanceObservation observe(GroupId groupId) {
                    GroupMembership membership = GroupMembership.bootstrap(
                            new GroupMembershipConfig(Set.of(new NodeId("n1"),
                                    new NodeId("n2"), new NodeId("n3")),
                                    Set.of(new NodeId("n4"), new NodeId("n5"))));
                    Map<NodeId, ReplicaObservation> replicas = new HashMap<>();
                    nodes.keySet().forEach(node -> replicas.put(node,
                            new ReplicaObservation(node, true,
                                    membership.configuration().participants().contains(node),
                                    5, false)));
                    return new RebalanceObservation(groupId, membership,
                            new NodeId("n1"), 5, false, replicas);
                }

                @Override
                public void changeMembership(GroupId id,
                                             AdminCommand.ChangeMembership request) {}

                @Override
                public void transferLeadership(GroupId id, NodeId target) {}

                @Override
                public SnapshotView snapshot(GroupId id) {
                    return captures.get() == 0 ? new SnapshotView(false, 0, 0, 0)
                            : new SnapshotView(true, 10, 1, 128);
                }

                @Override
                public SnapshotView captureSnapshot(GroupId id) {
                    captures.incrementAndGet();
                    return snapshot(id);
                }
            };
            NodeIntentStore intents = new NodeIntentStore() {
                @Override
                public NodePlacementState state(NodeId id) {
                    return unavailable.contains(id) ? NodePlacementState.UNAVAILABLE : NodePlacementState.ACTIVE;
                }

                @Override
                public void markDraining(NodeId id) {}

                @Override
                public void clearDraining(NodeId id) {}

                @Override
                public Set<NodeId> drainingNodes() {
                    return Set.of();
                }
            };
            AuthorizationPolicy authorization = new AuthorizationPolicy();
            operations = new OperationCoordinator(authorization,
                    ignored -> {}, 1, 2, 8);
            ControlInventory inventory = new ControlInventory(CLUSTER, registry,
                    Set.of(GROUP), administration, intents);
            PlacementControl placement = new PlacementControl(inventory, authorization);
            RebalanceAdministration unused = (RebalanceAdministration)
                    java.lang.reflect.Proxy.newProxyInstance(
                            RebalanceAdministration.class.getClassLoader(),
                            new Class<?>[] { RebalanceAdministration.class },
                            (proxy, method, args) -> {
                                throw new AssertionError("unexpected rebalance action");
                            });
            rebalanceExecutor = new RebalanceExecutor(unused,
                    new RebalanceExecutionPolicy(1, 1, Duration.ofMillis(10),
                            Duration.ofSeconds(1), Duration.ofSeconds(1),
                            Duration.ofSeconds(1), Duration.ofSeconds(1)));
            RebalanceControl rebalance = new RebalanceControl(inventory, placement,
                    rebalanceExecutor, operations, authorization, Duration.ofSeconds(1));
            ControlApiServices services = new ControlApiServices(inventory,
                    new GroupControl(CLUSTER, authorization, operations,
                            administration, Duration.ofSeconds(1)),
                    new SnapshotControl(CLUSTER, authorization, operations,
                            administration), placement, rebalance,
                    new NodeDrainControl(inventory, administration,
                            rebalance, operations, authorization),
                    operations, authorization);
            ControlPrincipal viewer = new ControlPrincipal("viewer", Set.of(
                    new RoleAssignment(Role.VIEWER,
                            new ControlResource.Cluster(CLUSTER))));
            ControlPrincipal admin = new ControlPrincipal("admin", Set.of(
                    new RoleAssignment(Role.ADMIN,
                            new ControlResource.Cluster(CLUSTER))));
            reads = new ControlReadModel(inventory, group -> {
                observations.incrementAndGet();
                return ObservedGroup.from(group, Instant.now(), nodes.keySet(), Map.of());
            });
            NodeTelemetryCache telemetry = new NodeTelemetryCache(node -> {
                probes.incrementAndGet();
                return new NodeTelemetry(node.value(), Instant.now().toString(),
                        NodeTelemetry.Availability.AVAILABLE,
                        io.hyperraft.control.observation.ObservationHealth.HEALTHY, List.of(),
                        List.of(new NodeTelemetry.Metric("hyperraft_runtime_queue_capacity", Map.of(), "256")), false);
            });
            ControlPrincipal restricted = new ControlPrincipal("restricted", Set.of(
                    new RoleAssignment(Role.VIEWER, new ControlResource.Group(CLUSTER, new GroupId("other")))));
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 8);
            server.createContext("/api/v1/", new AdminApiHandler(services,
                    new ApiKeyAuthenticator(Map.of(VIEWER_KEY, viewer,
                            ADMIN_KEY, admin, "r".repeat(40), restricted)),
                    new InventoryApi(reads, authorization, CLUSTER, telemetry),
                    new ReplicaStateApi(reads, authorization, CLUSTER)));
            server.createContext("/dashboard", new AdminDashboardHandler());
            server.start();
        }

        private HttpResponse<String> call(String method, String path, String key,
                                          String idempotency, String body) throws Exception {
            HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(
                    "http://127.0.0.1:" + server.getAddress().getPort() + path));
            if (key != null) {
                request.header("Authorization", "Bearer " + key);
            }
            if (idempotency != null) {
                request.header("Idempotency-Key", idempotency);
            }
            if (body != null) {
                request.header("Content-Type", "application/json");
            }
            request.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                    : HttpRequest.BodyPublishers.ofString(body));
            return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
        }

        @Override
        public void close() {
            server.stop(0);
            reads.close();
            operations.close();
            client.close();
            rebalanceExecutor.close();
        }
    }
}

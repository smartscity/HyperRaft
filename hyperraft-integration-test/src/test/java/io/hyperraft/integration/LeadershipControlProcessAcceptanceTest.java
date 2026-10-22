package io.hyperraft.integration;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.hyperraft.control.app.ControlLauncher;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.transport.peer.MessageType;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Kills and reopens the production Control launcher on its original authoritative files.
 *
 * <p>Three real Raft servers use Aeron and independent logs. The test-only
 * transport holds the single TimeoutNow packet; the Control process uses the
 * unmodified TLS and Admin clients. No test simulates a crash by invoking close.
 */
class LeadershipControlProcessAcceptanceTest {
    private static final String KEY = "process-acceptance-key-" + "a".repeat(32);
    private static final String OPERATOR_KEY = "process-operator-key-" + "b".repeat(32);
    private static final ObjectMapper JSON = new ObjectMapper();
    @TempDir Path directory;

    @Test
    void crashRetainsUnknownIntentAndManualRecoveryRestoresControlWithoutReplayingTarget() throws Exception {
        var tls = TestTlsIdentity.create(directory);
        List<Process> processes = new ArrayList<>();
        try (var faults = new FaultNetwork();
             var cluster = new RaftClusterHarness(directory.resolve("cluster"), 3, 0, faults);
             var ports = new ReservedEndpoints();
             var http = HttpClient.newBuilder().sslContext(tls.context()).build()) {
            cluster.startCluster();
            int source = cluster.awaitLeader();
            int target = cluster.followers().getFirst();
            var sourceConfig = cluster.server(source).config();
            int listenPort;
            try (var listener = new ServerSocket(0, 0, InetAddress.getLoopbackAddress())) {
                listenPort = listener.getLocalPort();
            }
            var replyId = new NodeId("control-process-reply");
            int replyPort = ports.reserve(replyId);
            var aeron = ((FaultTransportConfig) sourceConfig.transport()).aeron();
            var nodes = sourceConfig.discovery().registry().nodes().values().stream()
                    .map(node -> Map.of("id", node.nodeId().value(), "host", node.endpoint().host(),
                            "port", node.endpoint().port())).toList();
            Map<String, Object> config = new LinkedHashMap<>();
            config.put("clusterId", sourceConfig.clusterId().value());
            config.put("nodes", nodes);
            config.put("groups", List.of(RaftClusterHarness.GROUP.value()));
            config.put("completeGroupInventory", true);
            config.put("aeron", Map.of("directory", aeron.directory(), "peerStreamId", 2001,
                    "outboundCapacity", 2048, "sendTimeoutMillis", 2000, "maxPending", 64));
            config.put("reply", Map.of("host", "127.0.0.1", "port", replyPort));
            config.put("listen", Map.of("host", "127.0.0.1", "port", listenPort));
            config.put("tls", Map.of("keyStore", directory.resolve("control.p12").toString(),
                    "passwordEnvironment", "HYPERRAFT_TEST_TLS_PASSWORD"));
            config.put("metadataDirectory", directory.resolve("metadata").toString());
            config.put("keys", List.of(Map.of("principalId", "test-admin", "role", "ADMIN",
                    "scopeKind", "CLUSTER", "credentialEnvironment", "HYPERRAFT_TEST_ADMIN_KEY"),
                    Map.of("principalId", "test-operator", "role", "OPERATOR",
                            "scopeKind", "CLUSTER", "credentialEnvironment", "HYPERRAFT_TEST_OPERATOR_KEY")));
            UUID store = UUID.randomUUID();
            config.put("governance", Map.of("storeId", store.toString(), "initialize", true,
                    "maintainedAdminVersionFloor", 6));
            Path file = directory.resolve("control.json");
            Files.writeString(file, JSON.writeValueAsString(config));
            ports.release(replyId);
            Process first = launch(file, "first");
            processes.add(first);
            URI base = URI.create("https://127.0.0.1:" + listenPort + "/api/v1/");
            ready(http, base, first);
            String id = call(http, base, "POST", "groups/" + RaftClusterHarness.GROUP.value()
                    + "/leadership-transfers", "prepare", Map.of("target", cluster.nodeId(target).value()))
                    .path("operationId").asText();
            await(http, base, id, state -> state.path("phase").asText().equals("PREPARED"));
            rejected(http, base, "operations/" + id + "/execute-transfer", KEY,
                    "{\"ticket\":\"forged\"}", 400);
            rejected(http, base, "operations/" + id + "/execute-transfer", KEY, "{} {}", 400);
            rejected(http, base, "operations/" + id + "/leadership-recovery", KEY,
                    "{\"mode\":\"CHECK\",\"mode\":\"REVALIDATE_TERM\"}", 400);
            faults.delay(envelope -> envelope.message().type() == MessageType.TIMEOUT_NOW);
            var firstExecute = http.sendAsync(request(base, "operations/" + id + "/execute-transfer")
                    .header("Content-Type", "application/json").header("Idempotency-Key", "execute-a")
                    .POST(HttpRequest.BodyPublishers.ofString("{}")).build(), HttpResponse.BodyHandlers.ofString());
            var secondExecute = http.sendAsync(request(base, "operations/" + id + "/execute-transfer")
                    .header("Content-Type", "application/json").header("Idempotency-Key", "execute-b")
                    .POST(HttpRequest.BodyPublishers.ofString("{}")).build(), HttpResponse.BodyHandlers.ofString());
            assertEquals(202, firstExecute.get(5, TimeUnit.SECONDS).statusCode());
            assertEquals(202, secondExecute.get(5, TimeUnit.SECONDS).statusCode());
            cluster.await(Duration.ofSeconds(10), () -> faults.delayedCount() == 1);
            long oldTerm = cluster.nodeView(source).currentTerm();
            cluster.stopNode(target);
            first.destroyForcibly();
            assertTrue(first.waitFor(10, TimeUnit.SECONDS));
            config.put("governance", Map.of("storeId", store.toString(), "initialize", false,
                    "maintainedAdminVersionFloor", 6));
            Files.writeString(file, JSON.writeValueAsString(config));
            Process second = launch(file, "reopened");
            processes.add(second);
            ready(http, base, second);
            var restored = call(http, base, "GET", "operations/" + id + "/leadership", null, null);
            assertEquals("UNKNOWN_OUTCOME", restored.path("result").asText(), restored.toString());
            assertEquals("BLOCKED", restored.path("retryAdmission").asText());
            call(http, base, "POST", "operations/" + id + "/execute-transfer", "duplicate", Map.of());
            assertEquals(1, faults.delayedCount());
            cluster.writeLocally(source, 5);
            assertEquals(oldTerm, cluster.nodeView(source).currentTerm());
            call(http, base, "POST", "operations/" + id + "/leadership-recovery", "check",
                    Map.of("mode", "CHECK"));
            var checked = await(http, base, id, state -> state.path("recovery").path("state")
                    .asText().equals("FINISHED") && !state.path("attemptActive").asBoolean());
            assertEquals("BLOCKED", checked.path("retryAdmission").asText());
            assertEquals(oldTerm, cluster.nodeView(source).currentTerm(), "CHECK does not elect");
            rejected(http, base, "operations/" + id + "/leadership-recovery", OPERATOR_KEY,
                    JSON.writeValueAsString(Map.of("mode", "REVALIDATE_TERM",
                            "expectedRevision", checked.path("operationRevision").asText())), 403);
            rejected(http, base, "operations/" + id + "/leadership-recovery", KEY,
                    "{\"mode\":\"REVALIDATE_TERM\",\"expectedRevision\":\"1\"}", 409);
            rejected(http, base, "operations/" + id + "/leadership-recovery", KEY,
                    "{\"mode\":\"REVALIDATE_TERM\",\"expectedRevision\":2}", 400);
            assertEquals(oldTerm, cluster.nodeView(source).currentTerm(), "rejected requests do not elect");
            reviewRecovery(base, id, tls);
            checked = call(http, base, "GET", "operations/" + id + "/leadership", null, null);
            if (!checked.path("retryAdmission").asText().equals("ALLOWED")) {
                call(http, base, "POST", "operations/" + id + "/leadership-recovery", "manual-recovery",
                        Map.of("mode", "REVALIDATE_TERM",
                                "expectedRevision", checked.path("operationRevision").asText()));
            }
            var recovered = await(http, base, id,
                    state -> state.path("retryAdmission").asText().equals("ALLOWED"));
            assertEquals("UNKNOWN_OUTCOME", recovered.path("result").asText());
            assertEquals("TERM_FENCED", recovered.path("resolution").asText(), recovered.toString());
            assertTrue(recovered.path("observedTerm").asLong() > oldTerm);
            assertEquals(1, faults.delayedCount(), "no second original-target trigger");
            int current = cluster.awaitLeader();
            cluster.writeLocally(current, 7);
            faults.clearRules();
            cluster.startNode(target);
            faults.releaseDelayed();
            cluster.awaitConverged(12, List.of(5L, 7L));
            assertEquals(1, faults.releasedCount());
        } finally {
            for (var process : processes) {
                if (process.isAlive()) {
                    process.destroy();
                    if (!process.waitFor(5, TimeUnit.SECONDS)) {
                        process.destroyForcibly();
                        assertTrue(process.waitFor(5, TimeUnit.SECONDS));
                    }
                }
            }
        }
    }

    private void reviewRecovery(URI base, String id, TestTlsIdentity tls) throws Exception {
        String console = System.getProperty("hyperraft.mgt.root");
        if (console == null) {
            return;
        }
        try (var proxy = MgtAcceptanceProxy.start(Path.of(System.getProperty("hyperraft.mgt.node")),
                Path.of(console), base.resolve("/"), tls.certificate(), KEY, directory.resolve("mgt.log"));
             var browserHttp = HttpClient.newHttpClient()) {
            var page = browserHttp.send(HttpRequest.newBuilder(
                    proxy.origin().resolve("/operations/" + id)).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, page.statusCode());
            assertTrue(page.body().contains("HyperRaft MGT"));
            int seconds = Integer.getInteger("hyperraft.mgt.browserSeconds", 0);
            if (seconds > 0) {
                Path output = Files.createDirectories(Path.of(System.getProperty("hyperraft.acceptance.output")));
                Path release = output.resolve("browser-release");
                Files.deleteIfExists(release);
                Files.writeString(output.resolve("browser-ready.json"),
                        JSON.writeValueAsString(Map.of("origin", proxy.origin().toString(), "operationId", id)));
                long deadline = System.nanoTime() + Duration.ofSeconds(Math.min(seconds, 600)).toNanos();
                while (!Files.exists(release) && System.nanoTime() < deadline) {
                    Thread.sleep(100);
                }
            }
        }
    }

    private Process launch(Path config, String name) throws Exception {
        var command = List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "--add-exports=java.base/jdk.internal.misc=ALL-UNNAMED",
                "--add-opens=java.base/sun.nio.ch=ALL-UNNAMED", "-cp",
                System.getProperty("hyperraft.test.classpath", System.getProperty("java.class.path")),
                ControlLauncher.class.getName(), config.toString());
        var builder = new ProcessBuilder(command).redirectErrorStream(true)
                .redirectOutput(directory.resolve(name + ".log").toFile());
        builder.environment().put("HYPERRAFT_TEST_ADMIN_KEY", KEY);
        builder.environment().put("HYPERRAFT_TEST_OPERATOR_KEY", OPERATOR_KEY);
        builder.environment().put("HYPERRAFT_TEST_TLS_PASSWORD", "acceptance-only");
        return builder.start();
    }

    private void ready(HttpClient http, URI base, Process process) throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
        while (System.nanoTime() < deadline) {
            if (!process.isAlive()) {
                fail("Control process exited: " + Files.readString(directory.resolve(
                        Files.exists(directory.resolve("reopened.log")) ? "reopened.log" : "first.log")));
            }
            try {
                var response = http.send(request(base, "health").GET().build(),
                        HttpResponse.BodyHandlers.ofString());
                if (response.statusCode() == 200) {
                    return;
                }
            } catch (java.io.IOException starting) {
                // Only the idempotent health observation is retried.
            }
            Thread.sleep(50);
        }
        fail("Control listener did not become ready");
    }

    private static JsonNode await(HttpClient http, URI base, String id,
                                   Predicate<JsonNode> condition) throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(35).toNanos();
        JsonNode last;
        do {
            last = call(http, base, "GET", "operations/" + id + "/leadership", null, null);
            if (condition.test(last)) {
                return last;
            }
            Thread.sleep(100);
        } while (System.nanoTime() < deadline);
        fail("Control attempt did not settle: " + last);
        return last;
    }

    private static JsonNode call(HttpClient http, URI base, String method, String path,
                                  String key, Object body) throws Exception {
        var request = request(base, path);
        if (key != null) {
            request.header("Idempotency-Key", key);
        }
        if (body != null) {
            request.header("Content-Type", "application/json");
        }
        var response = http.send(request.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body))).build(),
                HttpResponse.BodyHandlers.ofString());
        assertTrue(response.statusCode() >= 200 && response.statusCode() < 300, response.body());
        return JSON.readTree(response.body());
    }

    private static HttpRequest.Builder request(URI base, String path) {
        return HttpRequest.newBuilder(base.resolve(path)).header("Authorization", "Bearer " + KEY)
                .timeout(Duration.ofSeconds(4));
    }

    private static void rejected(HttpClient http, URI base, String path, String credential,
                                  String body, int status) throws Exception {
        var response = http.send(request(base, path).setHeader("Authorization", "Bearer " + credential)
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(body)).build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(status, response.statusCode(), response.body());
    }
}

package io.hyperraft.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.hyperraft.control.api.GovernanceConfig;
import io.hyperraft.control.api.MultiCenterConfig;
import io.hyperraft.control.app.ControlLauncher;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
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
import static org.junit.jupiter.api.Assertions.*;

/**
 * Owns independent production Control processes, TLS entrypoints and deterministic cleanup.
 */
final class RebalanceControlProcessFixture implements AutoCloseable {
    static final String VIEWER_KEY = "rebalance-viewer-" + "d".repeat(32);
    static final String KEY = "rebalance-process-admin-" + "c".repeat(32);
    private static final ObjectMapper JSON = new ObjectMapper();
    private final Path root;
    private final Path file;
    private final UUID authority;
    private final Map<String, Object> configuration;
    private final List<Process> processes = new ArrayList<>();
    final TestTlsIdentity tls;
    final HttpClient http;
    final URI base;

    RebalanceControlProcessFixture(Path root, ClusterHarness cluster, UUID authority, List<GroupId> groups) throws Exception {
        this.root = Files.createDirectories(root);
        this.file = root.resolve("control.json");
        this.authority = authority;
        tls = TestTlsIdentity.create(root);
        http = HttpClient.newBuilder().sslContext(tls.context()).build();
        int listen;
        try (var socket = new ServerSocket(0, 0, InetAddress.getLoopbackAddress())) {
            listen = socket.getLocalPort();
        }
        base = URI.create("https://127.0.0.1:" + listen + "/api/v1/");
        try (var endpoints = new ReservedEndpoints()) {
            var reply = new NodeId("rebalance-control-reply");
            int port = endpoints.reserve(reply);
            configuration = new LinkedHashMap<>();
            configuration.put("clusterId", ClusterHarness.CLUSTER.value());
            configuration.put("nodes", cluster.discovery().registry().nodes().values().stream()
                    .map(node -> Map.of("id", node.nodeId().value(), "host", node.endpoint().host(),
                            "port", node.endpoint().port())).toList());
            configuration.put("groups", groups.stream().map(GroupId::value).toList());
            configuration.put("completeGroupInventory", true);
            configuration.put("aeron", Map.of("directory", cluster.aeronDirectory(), "peerStreamId", 2001,
                    "outboundCapacity", 2048, "sendTimeoutMillis", 2000, "maxPending", 64));
            configuration.put("reply", Map.of("host", "127.0.0.1", "port", port));
            configuration.put("listen", Map.of("host", "127.0.0.1", "port", listen));
            configuration.put("tls", Map.of("keyStore", root.resolve("control.p12").toString(),
                    "passwordEnvironment", "HYPERRAFT_TEST_TLS_PASSWORD"));
            configuration.put("metadataDirectory", root.resolve("metadata").toString());
            configuration.put("keys", List.of(Map.of("principalId", "test-admin", "role", "ADMIN",
                    "scopeKind", "CLUSTER", "credentialEnvironment", "HYPERRAFT_TEST_ADMIN_KEY"),
                    Map.of("principalId", "group-viewer", "role", "VIEWER", "scopeKind", "GROUP",
                            "scopeId", groups.getFirst().value(), "credentialEnvironment", "HYPERRAFT_TEST_VIEWER_KEY")));
        }
    }

    Process start(boolean initialize) throws Exception {
        return start(initialize, null);
    }

    Process start(boolean initialize, MultiCenterConfig topology) throws Exception {
        configuration.put("governance", new GovernanceConfig(authority, initialize, 7, topology));
        Files.writeString(file, JSON.writeValueAsString(configuration));
        Path output = root.resolve("process-" + processes.size() + ".log");
        var builder = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "--add-exports=java.base/jdk.internal.misc=ALL-UNNAMED", "--add-opens=java.base/sun.nio.ch=ALL-UNNAMED",
                "-cp", System.getProperty("hyperraft.test.classpath", System.getProperty("java.class.path")),
                ControlLauncher.class.getName(), file.toString())
                .redirectErrorStream(true).redirectOutput(output.toFile());
        builder.environment().put("HYPERRAFT_TEST_ADMIN_KEY", KEY);
        builder.environment().put("HYPERRAFT_TEST_VIEWER_KEY", VIEWER_KEY);
        builder.environment().put("HYPERRAFT_TEST_TLS_PASSWORD", "acceptance-only");
        var process = builder.start();
        processes.add(process);
        long deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
        while (System.nanoTime() < deadline) {
            assertTrue(process.isAlive(), () -> {
                try { return Files.readString(output); } catch (Exception failure) { return failure.toString(); }
            });
            try {
                if (send("GET", "health", null, null).statusCode() == 200) {
                    return process;
                }
            } catch (java.io.IOException starting) {
                // Readiness observation only; no mutation is retried.
            }
            Thread.sleep(50);
        }
        throw new AssertionError("Control did not become ready: " + Files.readString(output));
    }

    HttpRequest request(String method, String path, String key, Object body) throws Exception {
        return request(method, path, key, body, KEY);
    }

    HttpRequest request(String method, String path, String key, Object body, String credential) throws Exception {
        var request = HttpRequest.newBuilder(base.resolve(path)).timeout(Duration.ofSeconds(35))
                .header("Authorization", "Bearer " + credential);
        if (key != null) {
            request.header("Idempotency-Key", key);
        }
        if (body != null) {
            request.header("Content-Type", "application/json");
        }
        return request.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body instanceof String raw ? raw : JSON.writeValueAsString(body))).build();
    }

    HttpResponse<String> send(String method, String path, String key, Object body) throws Exception {
        try {
            return http.send(request(method, path, key, body), HttpResponse.BodyHandlers.ofString());
        } catch (HttpTimeoutException timeout) {
            // Capture before close() destroys the evidence; do not resend the request.
            try {
                System.err.println("Control HTTP timeout; parent threads: " + ProcessThreadDump.current());
                for (var process : processes) {
                    if (process.isAlive()) {
                        System.err.println("Control child threads: " + ProcessThreadDump.target(process));
                    }
                }
            } catch (RuntimeException captureFailure) {
                timeout.addSuppressed(captureFailure);
            }
            throw timeout;
        }
    }

    JsonNode call(String method, String path, String key, Object body) throws Exception {
        var response = send(method, path, key, body);
        assertTrue(response.statusCode() >= 200 && response.statusCode() < 300, response.body());
        return JSON.readTree(response.body());
    }

    JsonNode await(String id, Predicate<JsonNode> condition) throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(100).toNanos();
        JsonNode last;
        do {
            last = call("GET", "operations/" + id, null, null);
            if (condition.test(last)) {
                return last;
            }
            Thread.sleep(50);
        } while (System.nanoTime() < deadline);
        throw new AssertionError("S2 operation did not settle: " + last);
    }

    JsonNode recover(String id, String mode, String key, JsonNode previous) throws Exception {
        return call("POST", "operations/" + id + "/rebalance-recovery", key,
                Map.of("action", mode, "expectedOperationRevision", previous.path("rebalance").path("operationRevision").asText()));
    }

    static boolean settled(JsonNode value) {
        return !value.path("rebalance").path("recovery").path("active").asBoolean();
    }

    @Override
    public void close() throws Exception {
        try {
            for (var process : processes) {
                if (process.isAlive()) {
                    process.destroy();
                    if (!process.waitFor(5, TimeUnit.SECONDS)) {
                        process.destroyForcibly();
                        assertTrue(process.waitFor(5, TimeUnit.SECONDS));
                    }
                }
            }
        } finally {
            http.close();
            for (int index = 0; index < processes.size(); index++) {
                Path output = root.resolve("process-" + index + ".log");
                if (Files.isRegularFile(output)) {
                    String contents = Files.readString(output);
                    System.err.println("Control process " + index + " diagnostic tail:\n"
                            + contents.substring(Math.max(0, contents.length() - 65536)));
                }
            }
        }
    }
}

package io.hyperraft.benchmark;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.server.HyperRaftServer;
import io.hyperraft.tools.concurrent.ManagedExecutor;
import java.io.IOException;
import java.io.StringWriter;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Map;
import java.util.Properties;

/**
 * Serves authenticated read-only benchmark observations on a separate TCP port.
 *
 * <p>The process owns one bounded two-worker executor and the JDK HTTP listener.
 * There is no mutation endpoint. Run tokens are confined to an isolated lab
 * network or loopback; this benchmark adapter is not a public management API.
 */
final class BenchmarkDiagnostics implements AutoCloseable {
    private final HttpServer http;
    private final ManagedExecutor workers;

    BenchmarkDiagnostics(BenchmarkDeployment deployment, HyperRaftServer server,
                         Map<GroupId, CounterWorkload> counters) throws IOException {
        var local = deployment.servers().get(deployment.nodeIndex() - 1);
        http = HttpServer.create(new InetSocketAddress(local.node().endpoint().host(),
                local.controlPort()), 16);
        workers = BenchmarkExecutors.create("benchmark-diagnostics", 2, 16);
        try {
            http.setExecutor(workers.executor());
            http.createContext("/status", exchange -> serve(exchange, deployment, server, counters));
            http.start();
        } catch (RuntimeException failure) {
            close();
            throw failure;
        }
    }

    private static void serve(HttpExchange exchange, BenchmarkDeployment deployment,
                              HyperRaftServer server, Map<GroupId, CounterWorkload> counters)
            throws IOException {
        try (exchange) {
            String supplied = exchange.getRequestHeaders().getFirst("X-Benchmark-Token");
            if (!exchange.getRequestMethod().equals("GET")
                    || !exchange.getRequestURI().toString().equals("/status")) {
                exchange.sendResponseHeaders(404, -1);
                return;
            }
            if (supplied == null || !MessageDigest.isEqual(
                    supplied.getBytes(StandardCharsets.UTF_8),
                    deployment.token().getBytes(StandardCharsets.UTF_8))) {
                exchange.sendResponseHeaders(403, -1);
                return;
            }
            Properties data = new Properties();
            data.setProperty("runId", deployment.runId());
            data.setProperty("pid", Long.toString(ProcessHandle.current().pid()));
            data.setProperty("node", "node-" + deployment.nodeIndex());
            data.setProperty("groups", Integer.toString(deployment.groups()));
            ProcessTelemetry.capture().forEach((key, value) ->
                    data.setProperty("process." + key, value.toString()));
            for (var entry : counters.entrySet()) {
                ReplicaSample sample = ReplicaSample.capture(server, entry.getKey(), entry.getValue().value());
                String prefix = entry.getKey().value() + ".";
                data.setProperty(prefix + "role", sample.role());
                data.setProperty(prefix + "term", Long.toString(sample.term()));
                data.setProperty(prefix + "electionRound", Long.toString(sample.electionRound()));
                data.setProperty(prefix + "committed", Long.toString(sample.committed()));
                data.setProperty(prefix + "applied", Long.toString(sample.applied()));
                data.setProperty(prefix + "running", Boolean.toString(sample.running()));
                data.setProperty(prefix + "failure", sample.failure() == null ? "" : sample.failure());
                data.setProperty(prefix + "pendingWrites", Integer.toString(sample.pendingWrites()));
                data.setProperty(prefix + "pendingApply", Boolean.toString(sample.pendingApply()));
                data.setProperty(prefix + "counter", Long.toString(sample.counter()));
            }
            StringWriter text = new StringWriter();
            data.store(text, "benchmark diagnostics v1");
            byte[] body = text.toString().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "text/plain; charset=utf-8");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
        }
    }

    @Override
    public void close() {
        http.stop(0);
        workers.close();
    }
}

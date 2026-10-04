package io.hyperraft.observability.export;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.hyperraft.observability.diagnostic.DiagnosticRegistry;
import io.hyperraft.observability.diagnostic.HealthStatus;
import io.hyperraft.observability.metric.ObservationRegistry;
import io.hyperraft.tools.concurrent.BoundedExecutorFactory;
import io.hyperraft.tools.concurrent.ExecutorSpec;
import io.hyperraft.tools.concurrent.ManagedExecutor;
import io.hyperraft.tools.concurrent.ShutdownPolicy;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.Map;

/**
 * Owns the optional bounded Prometheus HTTP listener for one Server.
 *
 * <p>The listener reads only registry state. It never invokes a Replica,
 * storage file, Aeron agent, or diagnostic contributor during scrape. A
 * bounded worker and accept backlog keep exporter load separate from protocol
 * execution. Closing stops admission and releases the worker.
 */
public final class PrometheusHttpServer implements AutoCloseable {
    private final HttpServer server;
    private final ManagedExecutor workers;
    private final ObjectMapper json = new ObjectMapper();
    private boolean started;

    public PrometheusHttpServer(InetSocketAddress address,
                                ObservationRegistry observations) throws IOException {
        this(address, observations, null);
    }

    public PrometheusHttpServer(InetSocketAddress address,
                                ObservationRegistry observations,
                                DiagnosticRegistry diagnostics) throws IOException {
        Objects.requireNonNull(address, "address");
        Objects.requireNonNull(observations, "observations");
        workers = BoundedExecutorFactory.INSTANCE.create(new ExecutorSpec(
                "hyperraft-metrics-http", 1, 16,
                ShutdownPolicy.INTERRUPT_AFTER_TIMEOUT));
        try {
            server = HttpServer.create(address, 16);
            server.createContext("/metrics", exchange -> scrape(exchange, observations));
            if (diagnostics != null) {
                server.createContext("/health", exchange -> health(exchange, diagnostics));
                server.createContext("/diagnostics",
                        exchange -> diagnostics(exchange, diagnostics));
            }
            server.setExecutor(workers.executor());
        } catch (IOException | RuntimeException failure) {
            workers.close();
            throw failure;
        }
    }

    public synchronized void start() {
        if (started) {
            throw new IllegalStateException("Metrics listener already started");
        }
        server.start();
        started = true;
    }

    public InetSocketAddress address() {
        return server.getAddress();
    }

    @Override
    public synchronized void close() {
        server.stop(0);
        workers.close();
    }

    private static void scrape(HttpExchange exchange, ObservationRegistry observations)
            throws IOException {
        try (exchange) {
            if (!exchange.getRequestMethod().equals("GET")
                    || !exchange.getRequestURI().getPath().equals("/metrics")) {
                exchange.sendResponseHeaders(405, -1);
                return;
            }
            byte[] bytes = observations.scrape().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type",
                    "text/plain; version=0.0.4; charset=utf-8");
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
        }
    }

    private void health(HttpExchange exchange, DiagnosticRegistry diagnostics)
            throws IOException {
        try (exchange) {
            if (!exchange.getRequestMethod().equals("GET")) {
                exchange.sendResponseHeaders(405, -1);
                return;
            }
            var snapshot = diagnostics.snapshot();
            byte[] bytes = json.writeValueAsBytes(Map.of(
                    "clusterId", snapshot.clusterId(),
                    "nodeId", snapshot.nodeId(),
                    "health", snapshot.health().name()));
            replyJson(exchange, snapshot.health() == HealthStatus.UNHEALTHY ? 503 : 200, bytes);
        }
    }

    private void diagnostics(HttpExchange exchange, DiagnosticRegistry diagnostics)
            throws IOException {
        try (exchange) {
            if (!exchange.getRequestMethod().equals("GET")) {
                exchange.sendResponseHeaders(405, -1);
                return;
            }
            replyJson(exchange, 200, json.writeValueAsBytes(diagnostics.snapshot()));
        }
    }

    private static void replyJson(HttpExchange exchange, int status, byte[] bytes)
            throws IOException {
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
    }
}

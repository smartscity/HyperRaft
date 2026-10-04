package io.hyperraft.control.api;

import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import io.hyperraft.tools.concurrent.BoundedExecutorFactory;
import io.hyperraft.tools.concurrent.ExecutorSpec;
import io.hyperraft.tools.concurrent.ManagedExecutor;
import io.hyperraft.tools.concurrent.ShutdownPolicy;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.Objects;
import javax.net.ssl.SSLContext;

/**
 * Owns the optional TLS Admin listener and its shared bounded request workers.
 *
 * <p>The caller supplies a provisioned SSL context and controls the listener
 * lifecycle. No listener is created on a Raft Server, and stopping Control
 * cannot stop the data plane.
 */
public final class ControlHttpsServer implements AutoCloseable {
    private final HttpsServer server;
    private final ManagedExecutor workers;
    private boolean started;

    public ControlHttpsServer(InetSocketAddress address, SSLContext tls,
                              AdminApiHandler handler, int threads,
                              int queueCapacity) throws IOException {
        Objects.requireNonNull(address, "address");
        Objects.requireNonNull(tls, "tls");
        Objects.requireNonNull(handler, "handler");
        if (threads < 1 || queueCapacity < 1) {
            throw new IllegalArgumentException("invalid Admin request bounds");
        }
        workers = BoundedExecutorFactory.INSTANCE.create(new ExecutorSpec(
                "hyperraft-admin-http", threads, queueCapacity,
                ShutdownPolicy.INTERRUPT_AFTER_TIMEOUT));
        try {
            server = HttpsServer.create(address, Math.min(queueCapacity, 128));
            server.setHttpsConfigurator(new HttpsConfigurator(tls));
            server.createContext("/api/v1/", handler);
            server.createContext("/dashboard", new AdminDashboardHandler());
            server.setExecutor(workers.executor());
        } catch (IOException | RuntimeException failure) {
            workers.close();
            throw failure;
        }
    }

    public synchronized void start() {
        if (started) {
            throw new IllegalStateException("Admin listener already started");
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
}

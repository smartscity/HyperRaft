package io.hyperraft.integration;

import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.TimeUnit;

/**
 * Owns one optional production MGT proxy process for the operations acceptance task.
 *
 * <p>The proxy receives only test credentials and explicit trust for the temporary
 * Control certificate. Admission, request deadlines and routing remain production
 * behavior. Closing this fixture waits for the child, then forcibly reaps it if needed.
 */
final class MgtAcceptanceProxy implements AutoCloseable {
    private final Process process;
    private final URI origin;

    private MgtAcceptanceProxy(Process process, URI origin) {
        this.process = process;
        this.origin = origin;
    }

    /**
     * Starts the built Console against the real TLS Control endpoint on loopback.
     */
    static MgtAcceptanceProxy start(Path node, Path console, URI control,
                                    Path certificate, String key, Path log) throws Exception {
        if (!Files.isRegularFile(console.resolve("dist/index.html"))) {
            throw new IllegalStateException("build hyperraft-mgt before operationsAcceptance");
        }
        int port;
        try (ServerSocket reservation = new ServerSocket(0, 1,
                InetAddress.getByName("127.0.0.1"))) {
            port = reservation.getLocalPort();
        }
        ProcessBuilder builder = new ProcessBuilder(node.toString(), "server.mjs")
                .directory(console.toFile()).redirectErrorStream(true)
                .redirectOutput(log.toFile());
        builder.environment().put("ADMIN_API_BASE_URL", control.toString());
        builder.environment().put("HYPERRAFT_ADMIN_KEY", key);
        builder.environment().put("NODE_EXTRA_CA_CERTS", certificate.toString());
        builder.environment().remove("NODE_TLS_REJECT_UNAUTHORIZED");
        builder.environment().put("MGT_LISTEN_HOST", "127.0.0.1");
        builder.environment().put("MGT_LISTEN_PORT", Integer.toString(port));
        var proxy = new MgtAcceptanceProxy(builder.start(),
                URI.create("http://127.0.0.1:" + port));
        try {
            proxy.awaitReady();
            return proxy;
        } catch (Exception | Error failure) {
            proxy.close();
            throw failure;
        }
    }

    URI origin() {
        return origin;
    }

    /**
     * Requires the actual authenticated backend readiness response within ten seconds.
     */
    private void awaitReady() throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        try (HttpClient http = HttpClient.newHttpClient()) {
            while (process.isAlive() && System.nanoTime() < deadline) {
                try {
                    var response = http.send(HttpRequest.newBuilder(
                            origin.resolve("/api/v1/health")).timeout(Duration.ofSeconds(2))
                            .GET().build(), HttpResponse.BodyHandlers.ofString());
                    if (response.statusCode() == 200 && response.body().contains("SERVING")) {
                        return;
                    }
                } catch (java.io.IOException unavailable) {
                    // The bounded startup wait permits connection refusal before listen.
                }
                Thread.sleep(50);
            }
        }
        throw new IllegalStateException("MGT proxy did not reach the real Control endpoint");
    }

    @Override
    public void close() throws InterruptedException {
        process.destroy();
        if (!process.waitFor(5, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            if (!process.waitFor(5, TimeUnit.SECONDS)) {
                throw new IllegalStateException("MGT proxy did not stop");
            }
        }
    }
}

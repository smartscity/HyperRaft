package io.hyperraft.control.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import io.hyperraft.control.operation.ControlFailure;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies bounded ignored-body and JSON policies through actual HTTP exchanges.
 */
class AdminRequestBodyTest {
    @Test
    void oversizedJsonDoesNotWaitForASecondDiscardAllowance() throws Exception {
        try (var fixture = new Fixture();
             var socket = new java.net.Socket("127.0.0.1", fixture.server.getAddress().getPort())) {
            socket.setSoTimeout(5000);
            var output = socket.getOutputStream();
            output.write(("POST /json HTTP/1.1\r\nHost: localhost\r\n"
                    + "Content-Type: application/json\r\nContent-Length: 65536\r\n\r\n"
                    + "x".repeat(AdminRequestBody.MAX_BYTES + 1))
                    .getBytes(java.nio.charset.StandardCharsets.US_ASCII));
            output.flush();
            var input = new java.io.BufferedReader(new java.io.InputStreamReader(
                    socket.getInputStream(), java.nio.charset.StandardCharsets.US_ASCII));
            assertTrue(input.readLine().startsWith("HTTP/1.1 400"));
            String line;
            boolean closes = false;
            while ((line = input.readLine()) != null && !line.isEmpty()) {
                closes |= line.equalsIgnoreCase("Connection: close");
            }
            assertTrue(closes);
        }
    }

    @Test
    void emptyAndExactLimitIgnoredBodiesKeepTheirRejectionAndConnection() throws Exception {
        try (var fixture = new Fixture()) {
            for (String body : new String[] {"", "x".repeat(AdminRequestBody.MAX_BYTES)}) {
                var reply = fixture.post("discard", body, "text/plain");
                assertEquals(409, reply.statusCode());
                assertTrue(reply.headers().firstValue("Connection").isEmpty());
                assertEquals(200, fixture.post("json", "{}", "application/json").statusCode());
            }
        }
    }

    @Test
    void oversizedIgnoredBodyRetainsErrorAndDisablesReuse() throws Exception {
        try (var fixture = new Fixture()) {
            var reply = fixture.post("discard", "x".repeat(AdminRequestBody.MAX_BYTES + 1), "text/plain");
            assertEquals(409, reply.statusCode());
            assertEquals("close", reply.headers().firstValue("Connection").orElseThrow());
            assertEquals(200, fixture.post("json", "{}", "application/json").statusCode());
        }
    }

    @Test
    void jsonLimitTypeAndShapeRemainStrict() throws Exception {
        try (var fixture = new Fixture()) {
            String exact = "{\"x\":\"" + "x".repeat(AdminRequestBody.MAX_BYTES - 8) + "\"}";
            assertEquals(AdminRequestBody.MAX_BYTES, exact.length());
            assertEquals(200, fixture.post("json", exact, "application/json").statusCode());
            assertEquals(400, fixture.post("json", exact + " ", "application/json").statusCode());
            assertEquals(400, fixture.post("json", "{}", "text/plain").statusCode());
            assertEquals(400, fixture.post("json", "[]", "application/json").statusCode());
            assertEquals(400, fixture.post("json", "{", "application/json").statusCode());
            assertEquals(200, fixture.post("json", "{}", "application/json").statusCode());
        }
    }

    /**
     * Owns one real HTTP listener and its client for request-policy assertions.
     */
    private static final class Fixture implements AutoCloseable {
        private final HttpServer server;
        private final HttpClient client = HttpClient.newHttpClient();
        private final AdminRequestBody body = new AdminRequestBody(new ObjectMapper());

        private Fixture() throws Exception {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 8);
            server.createContext("/", exchange -> {
                try {
                    int status = 409;
                    if (exchange.getRequestURI().getPath().equals("/json")) {
                        try {
                            body.read(exchange);
                            status = 200;
                        } catch (ControlFailure invalid) {
                            status = 400;
                        }
                    }
                    body.discardBeforeResponse(exchange);
                    exchange.sendResponseHeaders(status, 1);
                    exchange.getResponseBody().write('x');
                } finally {
                    exchange.close();
                }
            });
            server.start();
        }

        private HttpResponse<String> post(String path, String value, String contentType) throws Exception {
            return client.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:"
                            + server.getAddress().getPort() + "/" + path))
                    .header("Content-Type", contentType).timeout(Duration.ofSeconds(5))
                    .POST(HttpRequest.BodyPublishers.ofString(value)).build(), HttpResponse.BodyHandlers.ofString());
        }

        @Override
        public void close() {
            server.stop(0);
            client.close();
        }
    }
}

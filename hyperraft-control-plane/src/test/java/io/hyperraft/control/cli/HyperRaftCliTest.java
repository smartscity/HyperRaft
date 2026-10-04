package io.hyperraft.control.cli;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.lang.reflect.Proxy;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HyperRaftCliTest {
    @Test
    void mutationUsesOnlyVersionedHttpsApiAndMachineOutput() {
        AtomicReference<HttpRequest> sent = new AtomicReference<>();
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        ByteArrayOutputStream errors = new ByteArrayOutputStream();
        int exit = HyperRaftCli.run(new String[] {
                "https://admin.example:8443", "drain", "node-5", "retry-1"
        }, "secret-value", request -> {
            sent.set(request);
            return response(202, "{\"operationId\":\"123\"}");
        }, new PrintStream(output), new PrintStream(errors));

        assertEquals(0, exit);
        assertEquals("POST", sent.get().method());
        assertEquals("https://admin.example:8443/api/v1/nodes/node-5/drain",
                sent.get().uri().toString());
        assertEquals("Bearer secret-value",
                sent.get().headers().firstValue("Authorization").orElseThrow());
        assertEquals("retry-1",
                sent.get().headers().firstValue("Idempotency-Key").orElseThrow());
        assertTrue(output.toString(StandardCharsets.UTF_8).contains("operationId"));
        assertFalse(output.toString(StandardCharsets.UTF_8).contains("secret-value"));
    }

    @Test
    void invalidUrlAndPermissionFailureHaveStableExitCodes() {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        ByteArrayOutputStream errors = new ByteArrayOutputStream();
        HyperRaftCli.Sender denied = request -> response(403,
                "{\"code\":\"NOT_AUTHORIZED\"}");
        assertEquals(2, HyperRaftCli.run(new String[] {
                "http://insecure", "cluster"
        }, "secret", denied, new PrintStream(output), new PrintStream(errors)));
        assertEquals(3, HyperRaftCli.run(new String[] {
                "https://admin.example", "cluster"
        }, "secret", denied, new PrintStream(output), new PrintStream(errors)));
    }

    @SuppressWarnings("unchecked")
    private static HttpResponse<String> response(int status, String body) {
        return (HttpResponse<String>) Proxy.newProxyInstance(
                HttpResponse.class.getClassLoader(),
                new Class<?>[] { HttpResponse.class },
                (proxy, method, args) -> switch (method.getName()) {
                    case "statusCode" -> status;
                    case "body" -> body;
                    default -> null;
                });
    }
}

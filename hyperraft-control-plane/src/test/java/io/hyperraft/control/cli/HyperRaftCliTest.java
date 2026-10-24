package io.hyperraft.control.cli;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.lang.reflect.Proxy;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HyperRaftCliTest {
    @Test
    void transferCommandsNeverRetryOrExecutePreparationImplicitly() {
        AtomicInteger sends = new AtomicInteger();
        AtomicReference<HttpRequest> sent = new AtomicReference<>();
        var output = new PrintStream(new ByteArrayOutputStream());
        HyperRaftCli.Sender unavailable = request -> {
            sends.incrementAndGet();
            sent.set(request);
            throw new java.io.IOException("lost response");
        };
        assertEquals(6, HyperRaftCli.run(new String[] {
                "https://admin.example", "leadership-prepare", "g1", "node-2", "prepare-key"
        }, "secret", unavailable, output, output));
        assertEquals(1, sends.get());
        assertEquals("/api/v1/groups/g1/leadership-transfers", sent.get().uri().getPath());
        assertEquals("{\"target\":\"node-2\"}", body(sent.get()));
        assertEquals(6, HyperRaftCli.run(new String[] {
                "https://admin.example", "leadership-execute", "operation-1", "execute-key"
        }, "secret", unavailable, output, output));
        assertEquals(2, sends.get());
        assertEquals("/api/v1/operations/operation-1/execute-transfer", sent.get().uri().getPath());
        assertEquals("{}", body(sent.get()));
    }

    @Test
    void manualRecoveryRequiresWriteImpactAcceptanceAndBindsRevision() {
        AtomicInteger sends = new AtomicInteger();
        AtomicReference<HttpRequest> sent = new AtomicReference<>();
        var output = new PrintStream(new ByteArrayOutputStream());
        HyperRaftCli.Sender sender = request -> {
            sends.incrementAndGet();
            sent.set(request);
            return response(202, "{}");
        };
        assertEquals(2, HyperRaftCli.run(new String[] {
                "https://admin.example", "leadership-recover", "operation-1", "REVALIDATE_TERM", "key"
        }, "secret", sender, output, output));
        assertEquals(0, sends.get());
        assertEquals(0, HyperRaftCli.run(new String[] {
                "https://admin.example", "leadership-recover", "operation-1", "REVALIDATE_TERM",
                "key", "9007199254740993", "--accept-write-interruption"
        }, "secret", sender, output, output));
        assertEquals(1, sends.get());
        assertEquals("/api/v1/operations/operation-1/leadership-recovery", sent.get().uri().getPath());
        assertEquals("{\"mode\":\"REVALIDATE_TERM\",\"expectedRevision\":\"9007199254740993\"}",
                body(sent.get()));
        assertEquals(0, HyperRaftCli.run(new String[] {
                "https://admin.example", "leadership-state", "operation-1"
        }, "secret", sender, output, output));
        assertEquals("GET", sent.get().method());
        assertFalse(sent.get().headers().firstValue("Idempotency-Key").isPresent());
    }

    @Test
    void rebalanceExecutionAndRecoveryBindExactIdsAndNeverResendOnLostResponse() throws Exception {
        var output = new PrintStream(new ByteArrayOutputStream());
        var sends = new AtomicInteger();
        var sent = new AtomicReference<HttpRequest>();
        HyperRaftCli.Sender sender = request -> {
            sends.incrementAndGet();
            sent.set(request);
            throw new java.io.IOException("response lost");
        };
        String id = java.util.UUID.randomUUID().toString();
        String digest = "a".repeat(64);
        assertEquals(6, HyperRaftCli.run(new String[] { "https://admin.example", "rebalance-execute",
                id, "1", digest, "execution-key" }, "secret", sender, output, output));
        assertEquals(1, sends.get());
        assertEquals("/api/v1/rebalance/plans/" + id + "/execute", sent.get().uri().getPath());
        var json = new com.fasterxml.jackson.databind.ObjectMapper();
        assertEquals("1", json.readTree(body(sent.get())).path("planRevision").asText());
        assertEquals(digest, json.readTree(body(sent.get())).path("digest").asText());
        assertEquals(6, HyperRaftCli.run(new String[] { "https://admin.example", "rebalance-recover",
                id, "RETIRE", "9007199254740993", "recovery-key" }, "secret", sender, output, output));
        assertEquals(2, sends.get());
        assertEquals("9007199254740993", json.readTree(body(sent.get())).path("expectedOperationRevision").asText());
        assertEquals(2, HyperRaftCli.run(new String[] { "https://admin.example", "rebalance-recover",
                id, "REVALIDATE_TERM", "3", "forbidden" }, "secret", sender, output, output));
        assertEquals(2, HyperRaftCli.run(new String[] { "https://admin.example", "rebalance-execute",
                id }, "secret", sender, output, output));
        assertEquals(2, sends.get(), "invalid requests never reach HTTP");
    }

    private static String body(HttpRequest request) {
        var subscriber = HttpResponse.BodySubscribers.ofString(StandardCharsets.UTF_8);
        request.bodyPublisher().orElseThrow().subscribe(new java.util.concurrent.Flow.Subscriber<>() {
            @Override
            public void onSubscribe(java.util.concurrent.Flow.Subscription subscription) {
                subscriber.onSubscribe(subscription);
            }

            @Override
            public void onNext(java.nio.ByteBuffer item) {
                subscriber.onNext(java.util.List.of(item));
            }

            @Override
            public void onError(Throwable failure) {
                subscriber.onError(failure);
            }

            @Override
            public void onComplete() {
                subscriber.onComplete();
            }
        });
        return subscriber.getBody().toCompletableFuture().join();
    }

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

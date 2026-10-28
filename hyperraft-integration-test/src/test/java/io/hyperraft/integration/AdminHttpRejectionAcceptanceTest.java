package io.hyperraft.integration;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.runtime.config.ElectionConfig;
import io.hyperraft.tools.concurrent.BoundedExecutorFactory;
import io.hyperraft.tools.concurrent.ExecutorSpec;
import io.hyperraft.tools.concurrent.ManagedExecutor;
import io.hyperraft.tools.concurrent.ShutdownPolicy;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies connection reuse across bounded HTTPS rejections with complete bodies.
 */
class AdminHttpRejectionAcceptanceTest {
    @RepeatedTest(8)
    void consecutiveRejectionsDoNotStrandSubsequentRequests(@TempDir Path root) throws Exception {
        GroupId group = new GroupId("rejected-upload");
        UUID authority = UUID.randomUUID();
        var election = new ElectionConfig(Duration.ofMillis(400), Duration.ofMillis(800),
                Duration.ofMillis(80));
        try (var cluster = ClusterHarness.governed(root.resolve("servers"), 3, 3, election,
                List.of(group), authority, (node, ignored) -> new CounterStateMachine(),
                (node, ignored) -> true, (node, aeron) -> aeron);
             var control = new RebalanceControlProcessFixture(root.resolve("control"), cluster,
                     authority, List.of(group));
             var observer = BoundedExecutorFactory.INSTANCE.create(new ExecutorSpec(
                     "test-http-observer", 1, 1, ShutdownPolicy.INTERRUPT_AFTER_TIMEOUT))) {
            cluster.startAll();
            Process process = control.start(true);
            for (int index = 0; index < 32; index++) {
                var request = HttpRequest.newBuilder(control.base.resolve("groups/" + group.value() + "/rebalance"))
                        .header("Authorization", "Bearer " + RebalanceControlProcessFixture.KEY)
                        .header("Idempotency-Key", "rejected-" + index)
                        .header("Content-Type", "application/json")
                        .timeout(Duration.ofSeconds(10))
                        .POST(HttpRequest.BodyPublishers.ofString("{}")).build();
                HttpResponse<String> response;
                if (index % 2 == 0) {
                    // Preserve coverage of the original blocking HttpClient entry point.
                    response = blocking(control.http, request, process, observer, index);
                } else {
                    var pending = control.http.sendAsync(request, HttpResponse.BodyHandlers.ofString());
                    try {
                        pending.get(3, TimeUnit.SECONDS);
                    } catch (java.util.concurrent.TimeoutException observing) {
                        System.err.println("Pending full-body rejection " + index + ": " + ProcessThreadDump.target(process));
                        System.err.println(ProcessThreadDump.current());
                    }
                    response = pending.get(11, TimeUnit.SECONDS);
                }
                assertEquals(409, response.statusCode(), response.body());
                assertTrue(response.body().contains("UPGRADE_REQUIRED"), response.body());
            }
            assertEquals(200, control.send("GET", "health", null, null).statusCode());
        }
    }

    /**
     * Observes a pending blocking request without changing its caller or deadline.
     *
     * <p>The test owns one bounded observer lane. Completion releases its latch;
     * diagnostic cleanup cannot replace the original HTTP failure or resend work.
     */
    private HttpResponse<String> blocking(HttpClient http, HttpRequest request, Process process,
                                          ManagedExecutor observer, int index) throws Exception {
        var completed = new CountDownLatch(1);
        var observation = observer.executor().submit(() -> {
            try {
                if (!completed.await(3, TimeUnit.SECONDS)) {
                    System.err.println("Pending blocking full-body rejection " + index + ": "
                            + ProcessThreadDump.target(process));
                    System.err.println(ProcessThreadDump.current());
                }
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            } catch (RuntimeException captureFailure) {
                System.err.println("HTTP observation unavailable: " + captureFailure.getClass().getName());
            }
        });
        try {
            return http.send(request, HttpResponse.BodyHandlers.ofString());
        } finally {
            completed.countDown();
            try {
                observation.get(5, TimeUnit.SECONDS);
            } catch (Exception captureFailure) {
                observation.cancel(true);
                if (captureFailure instanceof InterruptedException) {
                    Thread.currentThread().interrupt();
                }
                System.err.println("HTTP observer cleanup: " + captureFailure.getClass().getName());
            }
        }
    }
}

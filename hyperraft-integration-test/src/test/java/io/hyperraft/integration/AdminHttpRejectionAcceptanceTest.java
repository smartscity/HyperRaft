package io.hyperraft.integration;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.runtime.config.ElectionConfig;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies connection reuse across bounded HTTPS rejections with complete bodies.
 */
class AdminHttpRejectionAcceptanceTest {
    @Test
    void consecutiveRejectionsDoNotStrandSubsequentRequests(@TempDir Path root) throws Exception {
        GroupId group = new GroupId("rejected-upload");
        UUID authority = UUID.randomUUID();
        var election = new ElectionConfig(Duration.ofMillis(400), Duration.ofMillis(800),
                Duration.ofMillis(80));
        try (var cluster = ClusterHarness.governed(root.resolve("servers"), 3, 3, election,
                List.of(group), authority, (node, ignored) -> new CounterStateMachine(),
                (node, ignored) -> true, (node, aeron) -> aeron);
             var control = new RebalanceControlProcessFixture(root.resolve("control"), cluster,
                     authority, List.of(group))) {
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
                    response = control.http.send(request, HttpResponse.BodyHandlers.ofString());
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
}

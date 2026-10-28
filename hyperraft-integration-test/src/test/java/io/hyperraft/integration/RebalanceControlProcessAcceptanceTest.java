package io.hyperraft.integration;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.runtime.config.ElectionConfig;
import io.hyperraft.transport.peer.MessageType;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.io.CleanupMode;

/**
 * Exercises S2 through production TLS/HTTP and process death, with real six-node Aeron Raft.
 */
class RebalanceControlProcessAcceptanceTest {
    private static final GroupId GROUP = new GroupId("process-rebalance");
    private static final GroupId OTHER = new GroupId("unselected");
    @TempDir(cleanup = CleanupMode.ON_SUCCESS) Path directory;

    @Test
    void persistedPlanSurvivesProcessDeathAndRetiresItsChildWithoutRepeatingTheElection() throws Exception {
        var authority = UUID.randomUUID();
        var machines = new java.util.concurrent.ConcurrentHashMap<NodeId, CounterStateMachine>();
        var election = new ElectionConfig(Duration.ofMillis(400), Duration.ofMillis(800), Duration.ofMillis(80));
        try (var faults = new FaultNetwork(); var cluster = ClusterHarness.governed(directory.resolve("servers"),
                6, 3, election, List.of(GROUP, OTHER), authority, (node, group) -> {
                    var machine = new CounterStateMachine();
                    if (group.equals(GROUP)) {
                        machines.put(node, machine);
                    }
                    return machine;
                },
                (node, group) -> !node.equals(new NodeId("node-6")) || group.equals(OTHER),
                (node, aeron) -> new FaultTransportConfig(node, aeron, faults))) {
            for (int i = 0; i < cluster.size(); i++) {
                faults.register(cluster.id(i), cluster.endpoint(i));
            }
            cluster.startAll();
            cluster.await(() -> cluster.leaderIndex(GROUP) >= 0 && cluster.leaderIndex(OTHER) >= 0,
                    Duration.ofSeconds(20));
            var source = cluster.id(cluster.leaderIndex(GROUP));
            try (var control = new RebalanceControlProcessFixture(directory.resolve("control"), cluster,
                    authority, List.of(GROUP, OTHER)); var business = business(cluster)) {
                var process = control.start(true);
                assertEquals(200, control.http.send(control.request("GET", "capabilities?groupId=" + GROUP.value(),
                        null, null, RebalanceControlProcessFixture.VIEWER_KEY), HttpResponse.BodyHandlers.ofString()).statusCode());
                assertEquals(403, control.http.send(control.request("GET", "capabilities",
                        null, null, RebalanceControlProcessFixture.VIEWER_KEY), HttpResponse.BodyHandlers.ofString()).statusCode());
                assertEquals(403, control.http.send(control.request("GET", "capabilities?groupId=" + OTHER.value(),
                        null, null, RebalanceControlProcessFixture.VIEWER_KEY), HttpResponse.BodyHandlers.ofString()).statusCode());
                assertEquals("SUPPORTED", control.call("GET", "capabilities", null, null)
                        .path("control").path("rebalance-plan-v1").asText());
                var request = Map.of("groupIds", List.of(GROUP.value()), "constraints",
                        Map.of("excludedNodes", List.of(source.value())), "executionBudget",
                        Map.of("totalMillis", "90000", "stallMillis", "20000"));
                var plan = control.call("POST", "rebalance/plans", "preview", request);
                assertEquals("EXECUTABLE", plan.path("eligibility").asText(), plan.toString());
                String id = plan.path("planId").asText();
                String planPath = "rebalance/plans/" + id;
                var body = Map.of("planRevision", plan.path("planRevision").asText(), "digest", plan.path("digest").asText());
                assertEquals(201, control.http.send(control.request("POST", "rebalance/plans", "viewer-preview", request,
                        RebalanceControlProcessFixture.VIEWER_KEY), HttpResponse.BodyHandlers.ofString()).statusCode());
                assertEquals(403, control.http.send(control.request("POST", planPath + "/execute", "viewer-execute", body,
                        RebalanceControlProcessFixture.VIEWER_KEY), HttpResponse.BodyHandlers.ofString()).statusCode());
                assertEquals(403, control.http.send(control.request("POST", "rebalance/plans", "viewer-other",
                        Map.of("groupIds", List.of(OTHER.value())), RebalanceControlProcessFixture.VIEWER_KEY),
                        HttpResponse.BodyHandlers.ofString()).statusCode());
                assertEquals(plan, control.call("POST", "rebalance/plans", "preview", request));
                assertEquals("1", control.call("GET", planPath + "/groups?limit=1", null, null).path("total").asText());
                assertEquals("6", control.call("GET", planPath + "/nodes?limit=2", null, null).path("total").asText());
                assertEquals(400, control.send("POST", planPath + "/execute", "forged",
                        "{\"planRevision\":\"1\",\"digest\":\"" + plan.path("digest").asText()
                                + "\",\"target\":\"node-6\"}").statusCode());
                assertEquals(400, control.send("POST", planPath + "/execute", "duplicate-json",
                        "{\"planRevision\":\"1\",\"planRevision\":\"2\"}").statusCode());
                assertEquals(400, control.send("POST", planPath + "/execute", "trailing", "{} {}").statusCode());
                assertEquals(409, control.send("POST", "groups/" + GROUP.value() + "/rebalance", "legacy", Map.of()).statusCode());
                assertEquals(409, control.send("POST", "nodes/" + source.value() + "/drain", "drain", Map.of()).statusCode());
                faults.delay(message -> message.message().type() == MessageType.TIMEOUT_NOW);
                var first = control.http.sendAsync(control.request("POST", planPath + "/execute", "execute-1", body),
                        HttpResponse.BodyHandlers.ofString());
                var concurrent = control.http.sendAsync(control.request("POST", planPath + "/execute", "execute-2", body),
                        HttpResponse.BodyHandlers.ofString());
                var left = first.get(35, TimeUnit.SECONDS);
                var right = concurrent.get(35, TimeUnit.SECONDS);
                assertTrue(left.statusCode() == 202 || left.statusCode() == 200, left.body());
                assertTrue(right.statusCode() == 202 || right.statusCode() == 200, right.body());
                var json = new ObjectMapper();
                String operation = json.readTree(left.body()).path("operationId").asText();
                assertEquals(operation, json.readTree(right.body()).path("operationId").asText());
                try {
                    cluster.await(() -> faults.delayedCount() == 1, Duration.ofSeconds(30));
                } catch (AssertionError failure) {
                    System.err.println("Pending transfer: delayed=" + faults.delayedCount()
                            + ", selected=" + cluster.activeViews(GROUP)
                            + ", other=" + cluster.activeViews(OTHER));
                    try {
                        System.err.println("Pending operation: "
                                + control.call("GET", "operations/" + operation, null, null));
                    } catch (Exception captureFailure) {
                        failure.addSuppressed(captureFailure);
                    }
                    throw failure;
                }
                assertEquals(5L, business.execute(GROUP, new CounterStateMachine.Add(5))
                        .toCompletableFuture().get(20, TimeUnit.SECONDS));
                process.destroyForcibly();
                assertTrue(process.waitFor(10, TimeUnit.SECONDS));
                control.start(false);
                var restored = control.call("GET", "operations/" + operation, null, null);
                assertEquals("INDETERMINATE", restored.path("status").asText(), restored.toString());
                assertEquals("HELD", restored.path("rebalance").path("admission").asText());
                assertFalse(restored.path("rebalance").path("recovery").path("active").asBoolean());
                assertEquals(1, faults.delayedCount(), "restart must not repeat the child trigger");
                assertEquals(12L, business.execute(GROUP, new CounterStateMachine.Add(7))
                        .toCompletableFuture().get(20, TimeUnit.SECONDS));
                assertEquals(operation, control.call("POST", planPath + "/execute", "after-crash", body)
                        .path("operationId").asText());
                assertEquals(409, control.send("POST", "operations/" + operation + "/rebalance-recovery", "stale",
                        Map.of("action", "RETIRE", "expectedOperationRevision", "1")).statusCode());
                assertEquals(409, control.send("GET", "operations/" + operation + "/rebalance/groups?operationRevision=1",
                        null, null).statusCode());
                assertEquals(409, control.send("DELETE", "operations/" + operation, null, null).statusCode());
                review(control, id, operation, "");
                restored = control.call("GET", "operations/" + operation, null, null);
                var retirement = Map.of("action", "RETIRE", "expectedOperationRevision",
                        restored.path("rebalance").path("operationRevision").asText());
                var retireFirst = control.http.sendAsync(control.request("POST", "operations/" + operation + "/rebalance-recovery",
                        "retire-first", retirement), HttpResponse.BodyHandlers.ofString());
                var retireSecond = control.http.sendAsync(control.request("POST", "operations/" + operation + "/rebalance-recovery",
                        "retire-second", retirement), HttpResponse.BodyHandlers.ofString());
                var retirementStatuses = List.of(retireFirst.get(35, TimeUnit.SECONDS).statusCode(),
                        retireSecond.get(35, TimeUnit.SECONDS).statusCode());
                assertEquals(1, retirementStatuses.stream().filter(status -> status == 202).count());
                assertEquals(1, retirementStatuses.stream().filter(status -> status == 409).count());
                var retired = control.await(operation, RebalanceControlProcessFixture::settled);
                assertTrue(retired.path("rebalance").path("unresolvedStep").path("safeToClose").asBoolean(), retired.toString());
                control.recover(operation, "RESUME", "spent-permit", retired);
                var resumed = control.await(operation, RebalanceControlProcessFixture::settled);
                assertEquals("UNKNOWN", resumed.path("rebalance").path("historicalOutcome").asText());
                assertEquals(1, faults.delayedCount(), "RESUME cannot renew the spent transfer allowance");
                control.recover(operation, "CLOSE", "close", resumed);
                var closed = control.await(operation, RebalanceControlProcessFixture::settled);
                assertEquals("RELEASED", closed.path("rebalance").path("admission").asText(), closed.toString());
                assertEquals("UNKNOWN", closed.path("rebalance").path("historicalOutcome").asText());
                assertEquals(closed.path("rebalance").path("operationRevision"), control.recover(operation, "CLOSE", "already-closed", closed)
                        .path("rebalance").path("operationRevision"));
                assertEquals(1, faults.delayedCount());
                assertEquals("INCOMPLETE", control.call("GET", "operations/" + operation + "/rebalance/groups", null, null)
                        .path("items").get(0).path("state").asText());
                faults.clearRules();
                faults.releaseDelayed();
                var next = control.call("POST", "rebalance/plans", "next-preview", request);
                assertEquals("EXECUTABLE", next.path("eligibility").asText(), next.toString());
                var accepted = control.call("POST", "rebalance/plans/" + next.path("planId").asText() + "/execute", "next-execute",
                        Map.of("planRevision", next.path("planRevision").asText(), "digest", next.path("digest").asText()));
                var completed = control.await(accepted.path("operationId").asText(), RebalanceControlProcessFixture::settled);
                assertEquals("SUCCEEDED", completed.path("status").asText(), completed.toString());
                assertEquals("RELEASED", completed.path("rebalance").path("admission").asText());
                assertEquals(23L, business.execute(GROUP, new CounterStateMachine.Add(11))
                        .toCompletableFuture().get(20, TimeUnit.SECONDS));
                cluster.await(() -> java.util.stream.IntStream.range(0, cluster.size())
                        .filter(index -> cluster.server(index).replicas().containsKey(GROUP))
                        .allMatch(index -> machines.get(cluster.id(index)).observedValue() == 23), Duration.ofSeconds(20));
                for (int index = 0; index < cluster.size(); index++) {
                    if (cluster.server(index).replicas().containsKey(GROUP)) {
                        assertEquals(List.of(5L, 7L, 11L), machines.get(cluster.id(index)).appliedAmounts());
                    }
                }
                review(control, next.path("planId").asText(), operation, accepted.path("operationId").asText());
                assertEquals(1, faults.releasedCount(), "only the old packet was held and released");
                assertFalse(cluster.server(java.util.stream.IntStream.range(0, cluster.size())
                        .filter(index -> cluster.id(index).equals(source)).findFirst().orElseThrow()).replicas().containsKey(GROUP));
                for (int i = 0; i < cluster.size(); i++) {
                    assertTrue(cluster.server(i).replicas().containsKey(OTHER));
                }
            }
        }
    }
    @Test
    void stalePlanReportsConfigurationDifferenceWithoutBindingOrChangingTargets() throws Exception {
        var authority = UUID.randomUUID();
        var election = new ElectionConfig(Duration.ofMillis(400), Duration.ofMillis(800), Duration.ofMillis(80));
        try (var cluster = ClusterHarness.governed(directory.resolve("servers"), 6, 3, election,
                List.of(GROUP, OTHER), authority, (node, group) -> new CounterStateMachine(),
                (node, group) -> !node.equals(new NodeId("node-6")) || group.equals(OTHER),
                (node, aeron) -> aeron)) {
            cluster.startAll();
            cluster.await(() -> cluster.leaderIndex(GROUP) >= 0 && cluster.leaderIndex(OTHER) >= 0,
                    Duration.ofSeconds(20));
            try (var control = new RebalanceControlProcessFixture(directory.resolve("control"), cluster,
                    authority, List.of(GROUP, OTHER))) {
                control.start(true);
                var plan = control.call("POST", "rebalance/plans", "stale-preview",
                        Map.of("groupIds", List.of(GROUP.value())));
                var planPath = "rebalance/plans/" + plan.path("planId").asText();
                var before = control.call("GET", planPath + "/groups", null, null);
                var originalMembers = cluster.server(cluster.leaderIndex(GROUP)).replica(GROUP).queryMembership().configuration();
                changeLearner(cluster, authority, io.hyperraft.core.governance.AdminStepInput.Change.ADD_LEARNER);
                changeLearner(cluster, authority, io.hyperraft.core.governance.AdminStepInput.Change.REMOVE_LEARNER);
                assertEquals(originalMembers, cluster.server(cluster.leaderIndex(GROUP)).replica(GROUP)
                        .queryMembership().configuration(), "membership sets returned to the original values");
                var rejected = control.send("POST", planPath + "/execute", "stale-execute", Map.of(
                        "planRevision", plan.path("planRevision").asText(), "digest", plan.path("digest").asText()));
                assertEquals(409, rejected.statusCode(), rejected.body());
                var failure = new ObjectMapper().readTree(rejected.body());
                assertEquals("REPLAN_REQUIRED", failure.path("code").asText());
                assertEquals("configurationLogIndex", failure.path("conflict").path("field").asText());
                assertEquals(before.path("items").get(0).path("before").path("configurationLogIndex").asText(),
                        failure.path("conflict").path("expected").asText());
                assertNotEquals(failure.path("conflict").path("expected"), failure.path("conflict").path("actual"));
                assertTrue(control.call("GET", planPath, null, null).path("operationId").isNull());
                assertEquals(before, control.call("GET", planPath + "/groups", null, null));
                review(control, plan.path("planId").asText(), "", "");
            }
        }
    }

    private static void changeLearner(ClusterHarness cluster, UUID authority,
                                     io.hyperraft.core.governance.AdminStepInput.Change change) throws Exception {
        var runtime = cluster.server(cluster.leaderIndex(GROUP)).replica(GROUP);
        long budget = Duration.ofSeconds(3).toNanos();
        var proof = runtime.transfers().confirm(UUID.randomUUID(), 0, null, null, budget).get(5, TimeUnit.SECONDS);
        var input = new io.hyperraft.core.governance.AdminStepInput.Membership(change, cluster.id(4), null, false);
        var receiver = input.needsReceiver() ? new io.hyperraft.core.leadership.ReplicaIncarnation(
                cluster.server(4).replica(GROUP).stateSample().incarnation()) : null;
        var intent = new io.hyperraft.core.governance.AdminStepIntent(authority, UUID.randomUUID(), UUID.randomUUID(),
                ClusterHarness.CLUSTER, GROUP, proof.leaderId(), proof.incarnation().value(),
                new io.hyperraft.core.governance.AdminStepVersions.Membership(proof.term(), proof.configurationLogIndex(),
                        proof.configurationDigest(), receiver), input);
        var ticket = runtime.governance().prepare(intent, budget).get(5, TimeUnit.SECONDS);
        runtime.governance().start(ticket, UUID.randomUUID(), budget).get(5, TimeUnit.SECONDS);
        cluster.await(() -> {
            try {
                return runtime.governance().inspect(ticket, UUID.randomUUID(), budget).get(5, TimeUnit.SECONDS)
                        .effectState() == io.hyperraft.core.governance.AdminStepObservation.EffectState.COMPLETED;
            } catch (Exception unavailable) {
                return false;
            }
        }, Duration.ofSeconds(15));
    }

    private static io.hyperraft.client.HyperRaftClient business(ClusterHarness cluster) {
        var original = cluster.discovery().registry();
        var providers = new java.util.HashMap<NodeId, String>();
        original.nodes().keySet().forEach(node -> providers.put(node, "aeron"));
        var registry = new io.hyperraft.discovery.Registry(original.clusterNodes(), original.nodes(), providers);
        return io.hyperraft.client.HyperRaftClient.builder().clusterId(ClusterHarness.CLUSTER)
                .discovery(() -> registry).transport(new io.hyperraft.transport.aeron.config.AeronTransportConfig(
                        cluster.aeronDirectory(), 2001, 2048, 2000, false))
                .bootstrapNodes(original.nodes().keySet().stream().toList()).maxInflightRequests(32).build();
    }

    private void review(RebalanceControlProcessFixture control, String plan, String closed, String completed) throws Exception {
        String node = System.getProperty("hyperraft.mgt.node");
        if (node == null) {
            return;
        }
        try (var proxy = MgtAcceptanceProxy.start(Path.of(node), Path.of(System.getProperty("hyperraft.mgt.root")),
                control.base.resolve("/"), control.tls.certificate(), RebalanceControlProcessFixture.KEY,
                directory.resolve("mgt.log"))) {
            var page = control.http.send(java.net.http.HttpRequest.newBuilder(proxy.origin().resolve("/rebalance?planId=" + plan))
                    .timeout(Duration.ofSeconds(5)).GET().build(), HttpResponse.BodyHandlers.ofString());
            assertEquals(200, page.statusCode());
            assertTrue(page.body().contains("HyperRaft MGT"));
            int seconds = Integer.getInteger("hyperraft.mgt.browserSeconds", 0);
            if (seconds <= 0) {
                return;
            }
            var output = java.nio.file.Files.createDirectories(Path.of(System.getProperty("hyperraft.acceptance.output")));
            var release = output.resolve("browser-release");
            java.nio.file.Files.deleteIfExists(release);
            java.nio.file.Files.writeString(output.resolve("browser-ready.json"), new ObjectMapper().writeValueAsString(Map.of(
                    "origin", proxy.origin().toString(), "planId", plan, "closedOperation", closed,
                    "completedOperation", completed, "groupId", GROUP.value())));
            long deadline = System.nanoTime() + Duration.ofSeconds(Math.min(seconds, 900)).toNanos();
            while (!java.nio.file.Files.exists(release) && System.nanoTime() < deadline) {
                Thread.sleep(200);
            }
        }
    }

}

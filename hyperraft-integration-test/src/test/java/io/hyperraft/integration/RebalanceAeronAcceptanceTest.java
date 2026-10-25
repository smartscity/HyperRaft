package io.hyperraft.integration;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.JsonNode;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.runtime.config.ElectionConfig;
import io.hyperraft.transport.codec.DefaultCommandCodec;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.io.CleanupMode;

/**
 * Preserves migration, outage and partition acceptance through the saved-plan contract.
 *
 * <p>All mutations use the production TLS Control process and real Aeron owners.
 * Recovery is explicitly requested by the test; no legacy bare-transfer bypass is used.
 */
final class RebalanceAeronAcceptanceTest {
    private static final GroupId GROUP = new GroupId("rebalance-aeron");
    private static final GroupId OTHER = new GroupId("rebalance-hosting-other");
    private static final ElectionConfig ELECTION = new ElectionConfig(
            Duration.ofMillis(400), Duration.ofMillis(800), Duration.ofMillis(80));
    @TempDir(cleanup = CleanupMode.ON_SUCCESS) Path temporary;

    @Test
    void newVoterMigratesThroughSnapshotLearnerJointAndSafeCleanup() throws Exception {
        var authority = UUID.randomUUID();
        Map<NodeId, Map<GroupId, CounterStateMachine>> machines = new ConcurrentHashMap<>();
        try (var cluster = ClusterHarness.governed(temporary, 6, 3, ELECTION, List.of(GROUP, OTHER), authority,
                (node, group) -> {
                    var machine = new CounterStateMachine();
                    machines.computeIfAbsent(node, ignored -> new ConcurrentHashMap<>()).put(group, machine);
                    return machine;
                }, (node, group) -> !node.equals(new NodeId("node-6")) || group.equals(OTHER), (node, aeron) -> aeron)) {
            ready(cluster);
            int leader = cluster.leaderIndex(GROUP);
            var entry = cluster.server(leader).append(GROUP,
                    new DefaultCommandCodec().encode(new CounterStateMachine.Add(7))).get(10, TimeUnit.SECONDS);
            cluster.await(() -> cluster.server(leader).applyView(GROUP).appliedIndex() >= entry.index(), Duration.ofSeconds(20));
            cluster.await(() -> cluster.server(leader).applyView(GROUP).appliedIndex() >= entry.index(), Duration.ofSeconds(20));
            cluster.server(leader).captureSnapshot(GROUP).get(10, TimeUnit.SECONDS);
            try (var control = new RebalanceControlProcessFixture(temporary.resolve("control"), cluster, authority, List.of(GROUP, OTHER))) {
                control.start(true);
                var plan = preview(control, cluster.id(leader), "preview");
                var result = execute(control, plan);
                assertEquals("SUCCEEDED", result.path("status").asText(), result.toString());
                assertFalse(cluster.server(leader).replicas().containsKey(GROUP));
                assertTrue(cluster.server(5).replicas().containsKey(GROUP));
                assertEquals(7, machines.get(cluster.id(5)).get(GROUP).observedValue());
                for (int i = 0; i < cluster.size(); i++) {
                    assertTrue(cluster.server(i).replicas().containsKey(OTHER));
                }
                cluster.stop(leader);
                cluster.start(leader);
                assertFalse(cluster.server(leader).replicas().containsKey(GROUP));
                assertTrue(cluster.server(leader).replicas().containsKey(OTHER));
            }
        }
    }

    @Test
    void unavailableTargetBlocksWithoutRemovingVoterThenResumesAfterRestart() throws Exception {
        unavailable(5);
    }

    @Test
    void unavailableSourceBlocksCleanupThenResumesAfterRestart() throws Exception {
        unavailable(2);
    }

    private void unavailable(int index) throws Exception {
        var authority = UUID.randomUUID();
        try (var cluster = ClusterHarness.governed(temporary, 6, 3, ELECTION, List.of(GROUP, OTHER), authority,
                (node, group) -> new CounterStateMachine(),
                (node, group) -> !node.equals(new NodeId("node-6")) || group.equals(OTHER), (node, aeron) -> aeron)) {
            ready(cluster);
            try (var control = new RebalanceControlProcessFixture(temporary.resolve("control"), cluster, authority, List.of(GROUP, OTHER))) {
                control.start(true);
                var plan = preview(control, cluster.id(2), "before-outage");
                cluster.stop(index);
                var response = control.send("POST", "rebalance/plans/" + plan.path("planId").asText() + "/execute", "outage", executeBody(plan));
                assertEquals(409, response.statusCode(), response.body());
                cluster.await(() -> cluster.leaderIndex(GROUP) >= 0, Duration.ofSeconds(20));
                assertEquals(java.util.Set.of(cluster.id(0), cluster.id(1), cluster.id(2)),
                        cluster.server(cluster.leaderIndex(GROUP)).queryMembership(GROUP).configuration().voters());
                cluster.start(index);
                cluster.await(() -> cluster.leaderIndex(GROUP) >= 0 && cluster.leaderIndex(OTHER) >= 0, Duration.ofSeconds(20));
                // Restart changes receiver lifetime evidence: create and review a fresh preview.
                var next = preview(control, cluster.id(2), "after-restart");
                var result = execute(control, next);
                assertEquals("SUCCEEDED", result.path("status").asText(), result.toString());
                assertFalse(cluster.server(2).replicas().containsKey(GROUP));
                assertTrue(cluster.server(5).replicas().containsKey(GROUP));
            }
        }
    }

    @Test
    void peerPartitionDuringCatchUpKeepsSourceVoterUntilHeal() throws Exception {
        var authority = UUID.randomUUID();
        try (var network = new FaultNetwork(); var cluster = ClusterHarness.governed(temporary, 6, 3, ELECTION,
                List.of(GROUP, OTHER), authority, (node, group) -> new CounterStateMachine(),
                (node, group) -> !node.equals(new NodeId("node-6")) || group.equals(OTHER),
                (node, aeron) -> new FaultTransportConfig(node, aeron, network))) {
            for (int i = 0; i < cluster.size(); i++) {
                network.register(cluster.id(i), cluster.endpoint(i));
            }
            ready(cluster);
            int leader = cluster.leaderIndex(GROUP);
            var entry = cluster.server(leader).append(GROUP, new DefaultCommandCodec().encode(new CounterStateMachine.Add(3)))
                    .get(10, TimeUnit.SECONDS);
            cluster.await(() -> cluster.server(leader).applyView(GROUP).appliedIndex() >= entry.index(), Duration.ofSeconds(20));
            cluster.server(leader).captureSnapshot(GROUP).get(10, TimeUnit.SECONDS);
            try (var control = new RebalanceControlProcessFixture(temporary.resolve("control"), cluster, authority, List.of(GROUP, OTHER))) {
                control.start(true);
                // Retain the current Leader to isolate the catch-up fault from election recovery.
                NodeId source = cluster.id(leader == 2 ? 1 : 2);
                var plan = preview(control, source, "partition-preview");
                var targets = control.call("GET", "rebalance/plans/" + plan.path("planId").asText() + "/groups", null, null)
                        .path("items").get(0).path("target").path("voters");
                var originalVoters = java.util.Set.of(cluster.id(0).value(), cluster.id(1).value(), cluster.id(2).value());
                var target = new NodeId(java.util.stream.StreamSupport.stream(targets.spliterator(), false)
                        .map(JsonNode::asText).filter(value -> !originalVoters.contains(value)).findFirst().orElseThrow());
                network.drop(envelope -> envelope.message().groupId().equals(GROUP)
                        && (envelope.source().equals(target) || envelope.target().equals(target)));
                // Create a boundary this actual promotion target has not received.
                var newer = cluster.server(leader).append(GROUP,
                        new DefaultCommandCodec().encode(new CounterStateMachine.Add(4))).get(10, TimeUnit.SECONDS);
                cluster.await(() -> cluster.server(leader).applyView(GROUP).appliedIndex() >= newer.index(), Duration.ofSeconds(20));
                var paused = execute(control, plan);
                assertNotEquals("SUCCEEDED", paused.path("status").asText());
                assertEquals("HELD", paused.path("rebalance").path("admission").asText());
                assertEquals(java.util.Set.of(cluster.id(0), cluster.id(1), cluster.id(2)),
                        cluster.server(cluster.leaderIndex(GROUP)).queryMembership(GROUP).configuration().voters());
                network.clearRules();
                String operation = paused.path("operationId").asText();
                if (!paused.path("rebalance").path("unresolvedStep").path("safeToClose").asBoolean()) {
                    control.recover(operation, "CHECK", "check-healed", paused);
                    paused = control.await(operation, RebalanceControlProcessFixture::settled);
                }
                assertTrue(paused.path("rebalance").path("unresolvedStep").path("safeToClose").asBoolean(), paused.toString());
                control.recover(operation, "RESUME", "resume-healed", paused);
                var completed = control.await(operation, RebalanceControlProcessFixture::settled);
                assertEquals("SUCCEEDED", completed.path("status").asText(), completed.toString());
                assertTrue(cluster.server(5).replicas().containsKey(GROUP));
            }
        }
    }

    private static void ready(ClusterHarness cluster) throws Exception {
        cluster.startAll();
        cluster.await(() -> cluster.leaderIndex(GROUP) >= 0 && cluster.leaderIndex(OTHER) >= 0, Duration.ofSeconds(20));
    }

    private static JsonNode preview(RebalanceControlProcessFixture control, NodeId source, String key) throws Exception {
        var plan = control.call("POST", "rebalance/plans", key, Map.of("groupIds", List.of(GROUP.value()),
                "constraints", Map.of("excludedNodes", List.of(source.value())),
                "executionBudget", Map.of("totalMillis", "90000", "stallMillis", "10000")));
        assertEquals("EXECUTABLE", plan.path("eligibility").asText(), plan.toString());
        return plan;
    }

    private static Map<String, String> executeBody(JsonNode plan) {
        return Map.of("planRevision", plan.path("planRevision").asText(), "digest", plan.path("digest").asText());
    }

    private static JsonNode execute(RebalanceControlProcessFixture control, JsonNode plan) throws Exception {
        var operation = control.call("POST", "rebalance/plans/" + plan.path("planId").asText() + "/execute",
                "execute-" + plan.path("planId").asText(), executeBody(plan));
        return control.await(operation.path("operationId").asText(), RebalanceControlProcessFixture::settled);
    }
}

package io.hyperraft.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.hyperraft.control.api.MultiCenterConfig;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.runtime.config.ElectionConfig;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Crosses the deployment JSON, independent Control JVM, HTTPS and durable plan boundary.
 */
final class ThreeZoneControlProcessTest {
    private static final GroupId GROUP = new GroupId("protected");

    @Test
    void restartRejectsSavedPlanWhenOnlyTopologyRevisionChanges(@TempDir Path root) throws Exception {
        var authority = UUID.randomUUID();
        var election = new ElectionConfig(Duration.ofMillis(400), Duration.ofMillis(800), Duration.ofMillis(80));
        var groups = List.of(GROUP);
        try (var cluster = ClusterHarness.governed(root.resolve("servers"), 6, 3, election, groups, authority,
                (node, group) -> new CounterStateMachine(), (node, group) -> true, (node, aeron) -> aeron)) {
            cluster.startAll();
            cluster.await(() -> cluster.leaderIndex(GROUP) >= 0, Duration.ofSeconds(20));
            try (var control = new RebalanceControlProcessFixture(root.resolve("control"), cluster, authority, groups)) {
                var process = control.start(true, topology("one"));
                var blocked = control.call("POST", "rebalance/plans", "missing-zone",
                        Map.of("groupIds", List.of(GROUP.value()), "constraints",
                                Map.of("excludedNodes", List.of("node-3"))));
                assertEquals("DRAFT_BLOCKED", blocked.path("eligibility").asText(), blocked.toString());
                assertTrue(blocked.path("blockers").toString().contains("PLACEMENT_INSUFFICIENT_VOTER_ZONES"));
                var request = Map.of("groupIds", List.of(GROUP.value()));
                var plan = control.call("POST", "rebalance/plans", "before", request);
                assertEquals("EXECUTABLE", plan.path("eligibility").asText(), plan.toString());
                assertTrue(plan.path("policyVersion").asText().startsWith("3v2l-three-zone-v1-"));
                String path = "rebalance/plans/" + plan.path("planId").asText();
                process.destroyForcibly();
                assertTrue(process.waitFor(10, TimeUnit.SECONDS));

                control.start(false, topology("two"));
                assertEquals(plan, control.call("GET", path, null, null));
                var response = control.send("POST", path + "/execute", "stale",
                        Map.of("planRevision", "1", "digest", plan.path("digest").asText()));
                assertEquals(409, response.statusCode(), response.body());
                var error = new ObjectMapper().readTree(response.body());
                assertEquals("REPLAN_REQUIRED", error.path("code").asText());
                assertEquals("POLICY", error.path("conflict").path("kind").asText());
                assertTrue(control.call("GET", path, null, null).path("operationId").isNull());
            }
        }
    }

    private static MultiCenterConfig topology(String revision) {
        var locations = new ArrayList<MultiCenterConfig.Location>();
        var zones = List.of("a", "b", "c", "a", "b", "a");
        for (int i = 0; i < zones.size(); i++) {
            locations.add(new MultiCenterConfig.Location("node-" + (i + 1), "east", zones.get(i), "host-" + i));
        }
        var group = new MultiCenterConfig.ProtectedGroup(GROUP.value(), "east", List.of("a", "b", "c"));
        return new MultiCenterConfig(revision, locations, List.of(group));
    }
}

package io.hyperraft.control.observation;

import static org.junit.jupiter.api.Assertions.*;

import io.hyperraft.control.operation.ControlFailure;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.transport.rpc.AdminReplicaState;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class GroupReplicaStateTest {
    private static final NodeId LEADER = new NodeId("leader");
    private static final NodeId LEARNER = new NodeId("learner");
    private static final long BARRIER = 9007199254740993L;

    @Test
    void preservesLearnerAndSeparatesMatchCommitAndAppliedWithFixedBarrier() {
        var page = group(sample("leader", 7, 0, true), sample("learner", 7, 0, false))
                .page("c", Map.of());
        var row = learner(page);
        assertEquals("LEARNER", row.get("role"));
        var progress = (Map<?, ?>) row.get("catchUp");
        assertEquals("CAUGHT_UP", progress.get("phase"));
        assertEquals(Long.toString(BARRIER), progress.get("barrierIndex"));
        assertEquals(Long.toString(BARRIER + 1), progress.get("matchIndex"));
        assertEquals(Long.toString(BARRIER), progress.get("commitIndex"));
        assertEquals(Long.toString(BARRIER - 2), progress.get("appliedIndex"));
        assertEquals(false, ((Map<?, ?>) row.get("eligibility")).get("voter"));
    }

    @Test
    void staleAndIncompatibleObservationsNeverReportCaughtUp() {
        var mixed = learner(group(sample("leader", 8, 0, true), sample("learner", 7, 0, false))
                .page("c", Map.of()));
        assertEquals("LEARNER", mixed.get("role"));
        assertNotEquals("CAUGHT_UP", ((Map<?, ?>) mixed.get("catchUp")).get("phase"));
        assertNull(((Map<?, ?>) mixed.get("catchUp")).get("matchIndex"));
        var stale = learner(group(sample("leader", 7, 0, true), sample("learner", 7, 30001, false))
                .page("c", Map.of()));
        assertEquals("UNKNOWN", stale.get("role"));
        assertEquals("STALE", stale.get("availability"));
        assertNull(((Map<?, ?>) stale.get("catchUp")).get("appliedIndex"));
    }

    @Test
    void unreachableGroupKeepsRowsAndRejectsCrossSamplePagination() {
        var state = new GroupReplicaState(ReplicaStateObservation.unavailable(new GroupId("g")),
                Set.of(LEADER, LEARNER));
        var page = state.page("c", Map.of("limit", "1"));
        assertEquals(2, page.get("total"));
        assertNull(((Map<?, ?>) page.get("coverage")).get("expected"));
        assertEquals("UNKNOWN", rows(page).getFirst().get("role"));
        assertThrows(ControlFailure.class, () -> state.page("c", Map.of("viewId", "old")));
        assertThrows(IllegalArgumentException.class, () -> state.page("c", Map.of("limit", "101")));
        assertEquals(page.get("viewId"), state.page("c",
                Map.of("viewId", page.get("viewId").toString(), "offset", "1")).get("viewId"));
    }

    @Test
    void lossRetainsObservedMembersAndIgnoresUnrelatedUnsupportedNodes() {
        var cache = new ReplicaStateCache();
        var group = new GroupId("g");
        cache.publish(new ReplicaStateObservation(group,
                Map.of(LEADER, sample("leader", 7, 0, true)), Set.of(new NodeId("other")), Set.of()),
                Set.of(LEADER, LEARNER, new NodeId("other")));
        var first = cache.read(group, Set.of()).page("c", Map.of());
        assertEquals(0L, ((Map<?, ?>) first.get("coverage")).get("unsupported"));
        cache.publish(ReplicaStateObservation.unavailable(group), Set.of());
        var missing = cache.read(group, Set.of()).page("c", Map.of());
        assertEquals(2, missing.get("total"));
        assertEquals(2, ((Map<?, ?>) missing.get("coverage")).get("expected"));
        assertTrue(rows(missing).stream().allMatch(row -> row.get("role").equals("UNKNOWN")));
    }

    @Test
    void expiredApplyEvidenceInvalidatesMergedPhaseButPreservesLocalRole() {
        var target = sample("learner", 7, 0, false);
        var staleApply = new AdminReplicaState(target.schemaVersion(), target.clusterId(),
                target.groupId(), target.nodeId(), target.incarnation(), target.sampleRevision(),
                target.observedAt(), 0, target.role(), target.lifecycle(), target.term(),
                target.leaderId(), target.membership(), target.election(), target.replication(),
                new AdminReplicaState.Apply(UUID.randomUUID(), 1, target.observedAt(),
                        30_001, BARRIER - 2, "RUNNING"), target.readiness(), target.readinessReason());
        var row = learner(group(sample("leader", 7, 0, true), staleApply).page("c", Map.of()));
        assertEquals("LEARNER", row.get("role"));
        var progress = (Map<?, ?>) row.get("catchUp");
        assertEquals("UNKNOWN", progress.get("phase"));
        assertEquals("SAMPLE_EXPIRED", progress.get("reason"));
        assertNull(progress.get("observedAt"));
        assertEquals(Long.toString(BARRIER - 2), progress.get("appliedIndex"));
    }

    private static GroupReplicaState group(AdminReplicaState leader, AdminReplicaState learner) {
        return new GroupReplicaState(new ReplicaStateObservation(new GroupId("g"),
                Map.of(LEADER, leader, LEARNER, learner), Set.of(), Set.of()), Set.of());
    }

    private static Map<String, Object> learner(Map<String, Object> page) {
        return rows(page).stream().filter(row -> "learner".equals(row.get("nodeId")))
                .findFirst().orElseThrow();
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> rows(Map<String, Object> page) {
        return (List<Map<String, Object>>) page.get("replicas");
    }

    private static AdminReplicaState sample(String node, long term, long age, boolean leader) {
        return new AdminReplicaState(1, "c", "g", node, UUID.randomUUID(), 1,
                "2026-10-20T00:00:00Z", age,
                leader ? AdminReplicaState.Role.LEADER : AdminReplicaState.Role.LEARNER,
                AdminReplicaState.Lifecycle.RUNNING, term, "leader",
                new AdminReplicaState.Membership("STABLE", 0, "a".repeat(64),
                        true, List.of("leader"), List.of("learner")),
                new AdminReplicaState.Election(AdminReplicaState.ElectionPhase.NONE, null, null, null),
                new AdminReplicaState.Replication(leader ? AdminReplicaState.ReplicationPhase.UNKNOWN
                        : AdminReplicaState.ReplicationPhase.LOG_CATCHING_UP,
                        leader ? "NOT_APPLICABLE" : "OBSERVED", "leader", term, BARRIER, BARRIER + 20,
                        leader ? Map.of("learner", BARRIER + 1) : Map.of(),
                        leader ? Map.of("learner", BARRIER) : Map.of(),
                        AdminReplicaState.Durability.SYNC_CONFIRMED),
                new AdminReplicaState.Apply(UUID.randomUUID(), 1, "2026-10-20T00:00:00Z",
                        0, BARRIER - 2, "RUNNING"),
                AdminReplicaState.Readiness.UNKNOWN, "READINESS_NOT_SAMPLED");
    }
}

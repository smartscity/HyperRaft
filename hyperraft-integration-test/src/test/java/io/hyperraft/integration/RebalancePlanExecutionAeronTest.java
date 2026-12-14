package io.hyperraft.integration;

import static org.junit.jupiter.api.Assertions.*;

import io.hyperraft.client.admin.ControlClient;
import io.hyperraft.control.cluster.ControlInventory;
import io.hyperraft.control.group.ClientGroupAdministration;
import io.hyperraft.control.leadership.ClientLeadershipAdministration;
import io.hyperraft.control.leadership.LeadershipControl;
import io.hyperraft.control.leadership.LeadershipTransferJournal;
import io.hyperraft.control.node.FileNodeIntentStore;
import io.hyperraft.control.operation.GovernanceReservations;
import io.hyperraft.control.operation.OperationCoordinator;
import io.hyperraft.control.placement.PlacementPlanner;
import io.hyperraft.control.placement.PlacementTopology;
import io.hyperraft.control.rebalance.plan.*;
import io.hyperraft.control.security.*;
import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.*;
import io.hyperraft.core.topology.ThreeZonePolicy;
import io.hyperraft.core.topology.TopologyLocation;
import io.hyperraft.runtime.config.ElectionConfig;
import io.hyperraft.transport.aeron.config.AeronTransportConfig;
import io.hyperraft.transport.codec.DefaultCommandCodec;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Exercises the fixed-plan executor, actual snapshot/log catch-up, S1 child and cleanup over Aeron.
 */
class RebalancePlanExecutionAeronTest {
    private static final GroupId GROUP = new GroupId("plan-execution");
    private static final GroupId OTHER = new GroupId("plan-unselected");
    @TempDir Path directory;

    @Test
    void executesStoredPreviewOnceWithOneSharedWorkerAndPreservesBusinessData() throws Exception {
        execute(PlacementTopology.NONE);
    }

    @Test
    void replacesLeaderInsideItsZoneAndRejectsStaleTopologyBeforeExecution() throws Exception {
        execute(topology("inventory-1", false));
    }

    private static PlacementTopology topology(String revision, boolean colocateVoters) {
        var locations = new HashMap<NodeId, TopologyLocation>();
        for (int index = 0; index < 6; index++) {
            String zone = colocateVoters && index == 1 ? "A" : List.of("A", "B", "C").get(index % 3);
            locations.put(new NodeId("node-" + (index + 1)), new TopologyLocation("r", zone, "host-" + index));
        }
        var policy = new ThreeZonePolicy("r", Set.of("A", "B", "C"), locations);
        return new PlacementTopology(revision, locations, Map.of(GROUP, policy));
    }

    private static void assertStaleAndUnsafePlansBlocked(Function<PlacementTopology, ControlInventory> configured,
                                                         RebalanceObserver observer, PreparedRebalancePlan plan,
                                                         RebalancePlanRequest request) {
        var invalid = topology("inventory-1", true);
        for (var changed : List.of(PlacementTopology.NONE, topology("inventory-2", false), invalid)) {
            var checks = new RebalancePreconditions(configured.apply(changed), observer);
            var failure = assertThrows(RebalancePlanFailure.class, () -> checks.local(plan));
            assertEquals(RebalancePlanFailure.Reason.REPLAN_REQUIRED, failure.reason());
            assertEquals(RebalanceConflict.Kind.POLICY, failure.conflict().kind());
        }
        var builder = new RebalancePlanBuilder(configured.apply(invalid), observer, new PlacementPlanner());
        var blocked = builder.preview(UUID.randomUUID(), "admin", request, RebalanceReadBudget.preview());
        assertEquals(PreparedRebalancePlan.Eligibility.DRAFT_BLOCKED, blocked.eligibility());
        assertTrue(blocked.blockers().contains("CURRENT_THREE_ZONE_POLICY_VIOLATION:" + GROUP.value()),
                blocked.blockers().toString());
    }

    private void execute(PlacementTopology topology) throws Exception {
        UUID authority = UUID.randomUUID();
        var election = new ElectionConfig(Duration.ofMillis(400), Duration.ofMillis(800), Duration.ofMillis(80));
        Map<NodeId, Map<GroupId, CounterStateMachine>> machines = new ConcurrentHashMap<>();
        try (var cluster = ClusterHarness.governed(directory, 6, 3, election, List.of(GROUP, OTHER), authority,
                (node, group) -> {
                    var machine = new CounterStateMachine();
                    machines.computeIfAbsent(node, ignored -> new ConcurrentHashMap<>()).put(group, machine);
                    return machine;
                }, (node, group) -> !node.equals(new NodeId("node-6")) || group.equals(OTHER),
                (node, aeron) -> aeron); var endpoints = new ReservedEndpoints()) {
            cluster.startAll();
            cluster.await(() -> cluster.leaderIndex(GROUP) >= 0 && cluster.leaderIndex(OTHER) >= 0, Duration.ofSeconds(20));
            int originalLeader = cluster.leaderIndex(GROUP);
            var entry = cluster.server(originalLeader).append(GROUP,
                    new DefaultCommandCodec().encode(new CounterStateMachine.Add(7))).get(10, TimeUnit.SECONDS);
            cluster.await(() -> cluster.server(originalLeader).applyView(GROUP).appliedIndex() >= entry.index(),
                    Duration.ofSeconds(20));
            cluster.server(originalLeader).captureSnapshot(GROUP).get(10, TimeUnit.SECONDS);
            var node = new NodeId("plan-execution-client");
            var endpoint = new Endpoint("127.0.0.1", endpoints.reserve(node));
            endpoints.release(node);
            var auth = new AuthorizationPolicy();
            var admin = new ControlPrincipal("admin", Set.of(new RoleAssignment(Role.ADMIN,
                    new ControlResource.Cluster(ClusterHarness.CLUSTER))));
            var guards = new GovernanceReservations();
            Path metadata = directory.resolve("control");
            try (var client = new ControlClient(ClusterHarness.CLUSTER, cluster.discovery().registry(),
                    new AeronTransportConfig(cluster.aeronDirectory(), 2001, 2048, 2000, false), endpoint, 64);
                 var intents = new FileNodeIntentStore(metadata, ClusterHarness.CLUSTER, client.nodes());
                 var workers = new OperationCoordinator(auth, ignored -> {}, 1, 2, 16);
                 var leadership = new LeadershipControl(ClusterHarness.CLUSTER,
                         new LeadershipTransferJournal(metadata, ClusterHarness.CLUSTER, authority, true),
                         guards, workers, new ClientLeadershipAdministration(ClusterHarness.CLUSTER, client),
                         auth, ignored -> {}, 7)) {
                var administration = new ClientGroupAdministration(client, Duration.ofSeconds(3));
                Function<PlacementTopology, ControlInventory> configured = snapshot ->
                        new ControlInventory(ClusterHarness.CLUSTER, cluster.discovery().registry(),
                                Set.of(GROUP, OTHER), administration, intents, true, snapshot);
                var inventory = configured.apply(topology);
                var remote = new ClientGovernedAdministration(client);
                var observer = new RebalanceObserver(ClusterHarness.CLUSTER, authority, remote);
                cluster.await(() -> {
                    try {
                        observer.group(GROUP, RebalanceReadBudget.preview());
                        return true;
                    } catch (RuntimeException unavailable) {
                        return false;
                    }
                }, Duration.ofSeconds(20));
                var store = new RebalancePlanStore(metadata, ClusterHarness.CLUSTER, authority,
                        true, guards, System.currentTimeMillis());
                try (var control = new RebalancePlanControl(inventory, store, remote, leadership, workers, auth, ignored -> {})) {
                    var request = new RebalancePlanRequest(List.of(GROUP.value()),
                            new RebalancePlanRequest.Constraints(List.of(), List.of(cluster.id(originalLeader).value())),
                            1, new RebalancePlanBudget(90_000, 30_000, 20, 1, 300_000));
                    var plan = control.preview(admin, request, "preview");
                    assertEquals(PreparedRebalancePlan.Eligibility.EXECUTABLE, plan.eligibility(), plan.blockers().toString());
                    if (topology.policy(GROUP).isPresent()) {
                        var policy = topology.policy(GROUP).orElseThrow();
                        var desired = plan.target(GROUP.value()).placement();
                        assertTrue(policy.accepts(desired.voters(), desired.learners()));
                        assertTrue(desired.voters().contains(cluster.id(originalLeader + 3)));
                        var diagnostic = new PlacementPlanner().plan(inventory.placementInput());
                        assertTrue(policy.covers(diagnostic.targets().get(GROUP).voters()));
                        assertStaleAndUnsafePlansBlocked(configured, observer, plan, request);
                    } else {
                        assertEquals("3v2l-v1", plan.policyVersion());
                    }
                    String digest = RebalancePlanCodec.digest(plan);
                    var operation = control.execute(admin, plan.planId(), digest, 1, "execute");
                    assertEquals(operation.operationId(), control.execute(
                            admin, plan.planId(), digest, 1, "another-key").operationId());
                    long deadline = System.nanoTime() + Duration.ofSeconds(100).toNanos();
                    RebalanceExecutionIntent result;
                    do {
                        result = control.get(admin, operation.operationId());
                        if (result.attempt().finished() && !control.active(operation.operationId())) {
                            break;
                        }
                        TimeUnit.MILLISECONDS.sleep(20);
                    } while (System.nanoTime() < deadline);
                    assertEquals(RebalanceExecutionIntent.Status.COMPLETED, result.status(), result.toString());
                    assertTrue(result.released());
                    assertTrue(result.progress().transferConsumedGroups().contains(GROUP.value()));
                    assertEquals(List.of(GROUP.value()), result.progress().completedGroups());
                    assertEquals(plan, control.plan(admin, plan.planId()));
                    var actual = observer.group(GROUP, RebalanceReadBudget.preview()).actual();
                    var target = plan.target(GROUP.value()).placement();
                    assertEquals(target.voters(), actual.membership().configuration().voters());
                    topology.policy(GROUP).ifPresent(policy -> {
                        for (String zone : policy.zones()) {
                            var survivors = new HashSet<>(target.voters());
                            survivors.removeIf(id -> policy.locations().get(id).zone().equals(zone));
                            assertTrue(actual.membership().hasQuorum(survivors));
                        }
                    });
                    assertEquals(target.learners(), actual.membership().configuration().learners());
                    assertEquals(target.nodes(), actual.hostedNodes());
                    assertFalse(cluster.server(originalLeader).replicas().containsKey(GROUP));
                    assertTrue(cluster.server(5).replicas().containsKey(GROUP));
                    assertEquals(7, machines.get(cluster.id(5)).get(GROUP).observedValue());
                    for (int index = 0; index < cluster.size(); index++) {
                        assertTrue(cluster.server(index).replicas().containsKey(OTHER));
                    }
                    cluster.stop(originalLeader);
                    cluster.start(originalLeader);
                    assertFalse(cluster.server(originalLeader).replicas().containsKey(GROUP));
                    assertTrue(cluster.server(originalLeader).replicas().containsKey(OTHER));
                }
            }
        }
    }
}

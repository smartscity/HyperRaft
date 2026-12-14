package io.hyperraft.control.placement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.topology.ThreeZonePolicy;
import io.hyperraft.core.topology.TopologyLocation;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/**
 * Verifies hard voter diversity independently of soft labels, load and input order.
 */
final class ThreeZonePlacementTest {
    private static final ClusterId CLUSTER = new ClusterId("cluster");
    private static final GroupId GROUP = new GroupId("protected");
    private static final GroupId OTHER = new GroupId("ordinary");
    private static final Set<String> ZONES = Set.of("a", "b", "c");
    private final List<NodeId> nodes = IntStream.range(0, 8).mapToObj(i -> new NodeId("n" + i)).toList();
    private final PlacementPlanner planner = new PlacementPlanner();

    @Test
    void onlyEnrolledGroupRequiresThreeZonesAndTheChosenRegion() {
        var topology = topology(locations());
        var first = GroupPlacementRequest.newGroup(GROUP);
        var second = request(OTHER, Set.copyOf(nodes.subList(0, 5)));
        var input = input(topology, List.of(first, second));
        var plan = planner.plan(input);
        var protectedTarget = plan.targets().get(GROUP);
        var policy = topology.policy(GROUP).orElseThrow();
        assertTrue(policy.accepts(protectedTarget.voters(), protectedTarget.learners()));
        assertTrue(protectedTarget.voters().contains(nodes.get(5)));
        assertFalse(protectedTarget.nodes().contains(nodes.get(6)));
        assertFalse(protectedTarget.nodes().contains(nodes.get(7)));
        assertEquals(Set.copyOf(nodes.subList(0, 5)), plan.targets().get(OTHER).nodes());
        assertEquals(1, plan.diagnostics().voterDomainDegradedGroups());
        assertEquals(plan, planner.plan(new PlacementInput(CLUSTER, input.nodes().reversed(),
                input.groups().reversed(), PlacementPolicy.DEFAULT, topology)));
    }

    @Test
    void fiveCandidatesInTwoZonesCannotSatisfyAProtectedGroupEvenWithUniqueSoftLabels() {
        var restricted = request(GROUP, Set.copyOf(nodes.subList(0, 5)));
        var groups = List.of(GroupPlacementRequest.newGroup(OTHER), restricted);
        var failure = assertThrows(PlacementFailure.class, () -> planner.plan(input(topology(locations()), groups)));
        assertEquals(PlacementFailure.Reason.INSUFFICIENT_VOTER_ZONES, failure.reason());
        assertEquals(GROUP, failure.groupId());
        assertEquals(2, planner.plan(input(PlacementTopology.NONE, groups)).targets().size());
    }

    @Test
    void partialOrConflictingInventoriesAndSharedPhysicalHostsAreRejected() {
        var locations = locations();
        var topology = topology(locations);
        var ids = Set.copyOf(nodes);
        assertThrows(IllegalArgumentException.class, () -> topology.validateInventory(ids, Set.of(GROUP), false));
        assertThrows(IllegalArgumentException.class, () -> topology.validateInventory(ids, Set.of(OTHER), true));
        assertThrows(IllegalArgumentException.class, () -> topology.validateInventory(Set.of(), Set.of(GROUP), true));
        var policy = topology.policy(GROUP).orElseThrow();
        locations.put(nodes.get(0), new TopologyLocation("r", "a", "duplicate"));
        assertThrows(IllegalArgumentException.class, () -> new PlacementTopology("one", locations, Map.of(GROUP, policy)));
        locations.put(nodes.get(1), new TopologyLocation("r", "b", "duplicate"));
        assertThrows(IllegalArgumentException.class, () -> topology(locations));
        assertFalse(policy.allows(new NodeId("unknown")));
        assertFalse(policy.covers(Set.copyOf(nodes.subList(0, 3))));
    }

    @Test
    void topologyFingerprintBindsHostAndGroupEvenWhenRevisionIsReused() {
        var first = locations();
        var snapshot = topology(first);
        assertEquals(snapshot.fingerprint(), topology(Map.copyOf(first)).fingerprint());
        var other = new PlacementTopology("one", first, Map.of(OTHER, snapshot.policy(GROUP).orElseThrow()));
        assertNotEquals(snapshot.fingerprint(), other.fingerprint());
        first.put(nodes.get(0), new TopologyLocation("r", "a", "new-host"));
        assertNotEquals(snapshot.fingerprint(), topology(first).fingerprint());
        assertEquals("h0", snapshot.policy(GROUP).orElseThrow().locations().get(nodes.get(0)).host());
    }

    private PlacementTopology topology(Map<NodeId, TopologyLocation> locations) {
        var policy = new ThreeZonePolicy("r", ZONES, locations);
        return new PlacementTopology("one", locations, Map.of(GROUP, policy));
    }

    private Map<NodeId, TopologyLocation> locations() {
        var result = new HashMap<NodeId, TopologyLocation>();
        var zones = List.of("a", "b", "a", "b", "b", "c", "c", "d");
        for (int i = 0; i < nodes.size(); i++) {
            result.put(nodes.get(i), new TopologyLocation(i == 6 ? "other" : "r", zones.get(i), "h" + i));
        }
        return result;
    }

    private PlacementInput input(PlacementTopology topology, List<GroupPlacementRequest> groups) {
        var inventory = nodes.stream().map(id -> new PlacementNode(CLUSTER, id, NodePlacementState.ACTIVE,
                new NodeLoad(0, 0), "soft-" + id.value())).toList();
        return new PlacementInput(CLUSTER, inventory, groups, PlacementPolicy.DEFAULT, topology);
    }

    private static GroupPlacementRequest request(GroupId group, Set<NodeId> allowed) {
        return new GroupPlacementRequest(group, CurrentGroupPlacement.empty(group),
                new PlacementConstraints(allowed, Set.of()));
    }
}

package io.hyperraft.control.placement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.membership.model.GroupMembership;
import io.hyperraft.core.membership.model.GroupMembershipConfig;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * Behavioral acceptance for deterministic, pure desired placement.
 */
final class PlacementPlannerTest {
    private static final ClusterId CLUSTER = new ClusterId("placement-cluster");
    private final PlacementPlanner planner = new PlacementPlanner();

    @Test
    void fiveNodesRotateThreeVoterRolesAcrossHundredGroups() {
        PlacementPlan plan = planner.plan(emptyInput(5, 100));
        assertEquals(100, plan.targets().size());
        assertEquals(500, plan.diagnostics().targetReplicaAssignments());
        for (GroupPlacementTarget target : plan.targets().values()) {
            assertEquals(3, target.voters().size());
            assertEquals(2, target.learners().size());
            assertEquals(5, target.nodes().size());
        }
        NodeDistribution distribution = plan.diagnostics().targetDistribution();
        assertFalse(plan.diagnostics().failureDomainMetadataAvailable());
        distribution.byNode().values().forEach(load -> {
            assertEquals(100, load.total());
            assertEquals(60, load.voters());
            assertEquals(40, load.learners());
        });
    }

    @Test
    void tenNodesBalanceReplicaVoterAndLearnerCounts() {
        PlacementPlan plan = planner.plan(emptyInput(10, 100));
        NodeDistribution distribution = plan.diagnostics().targetDistribution();
        assertEquals(500, plan.diagnostics().targetReplicaAssignments());
        assertTrue(distribution.total().skew() <= 1);
        assertTrue(distribution.voters().skew() <= 1);
        assertTrue(distribution.learners().skew() <= 1);
        assertEquals(50, distribution.total().average());
        assertEquals(30, distribution.voters().average());
        assertEquals(20, distribution.learners().average());
    }

    @Test
    void reorderedInputAndRepeatedPlanningProduceIdenticalTargets() {
        PlacementInput input = emptyInput(10, 100);
        PlacementPlan first = planner.plan(input);
        List<PlacementNode> nodes = new ArrayList<>(input.nodes());
        List<GroupPlacementRequest> groups = new ArrayList<>(input.groups());
        Collections.reverse(nodes);
        Collections.reverse(groups);
        PlacementInput reversed = new PlacementInput(CLUSTER, nodes, groups,
                PlacementPolicy.DEFAULT);
        assertEquals(first, planner.plan(input));
        assertEquals(first, planner.plan(reversed));
        assertEquals(first, planner.plan(reversed));
    }

    @Test
    void balancedExistingPlacementIsRetainedWithoutMovement() {
        PlacementInput empty = emptyInput(10, 100);
        PlacementPlan first = planner.plan(empty);
        PlacementPlan second = planner.plan(withCurrent(empty, first));
        assertEquals(first.targets(), second.targets());
        assertEquals(new PlacementMovement(0, 0, 0), second.diagnostics().movement());
    }

    @Test
    void newlyAddedNodeReceivesBoundedMovement() {
        PlacementInput initial = emptyInput(10, 100);
        PlacementPlan before = planner.plan(initial);
        PlacementInput current = withCurrent(initial, before);
        List<PlacementNode> expanded = new ArrayList<>(current.nodes());
        NodeId addedNode = new NodeId("node-10");
        expanded.add(new PlacementNode(CLUSTER, addedNode, NodePlacementState.ACTIVE,
                new NodeLoad(0, 0), null));
        PlacementPlan after = planner.plan(new PlacementInput(CLUSTER, expanded,
                current.groups(), PlacementPolicy.DEFAULT));
        assertTrue(after.diagnostics().targetDistribution().byNode()
                .get(addedNode).total() > 0);
        assertTrue(after.diagnostics().targetDistribution().total().skew() <= 1);
        assertTrue(after.diagnostics().targetDistribution().voters().skew() <= 1);
        assertTrue(after.diagnostics().targetDistribution().learners().skew() <= 1);
        assertTrue(after.diagnostics().movement().addedNodes() < 200);
        assertTrue(after.diagnostics().movement().addedNodes() > 0);
    }

    @Test
    void drainingNodeDisappearsFromTargetWithoutChangingCurrentView() {
        PlacementInput initial = emptyInput(10, 100);
        PlacementPlan before = planner.plan(initial);
        PlacementInput current = withCurrent(initial, before);
        CurrentGroupPlacement firstBefore = current.groups().get(0).current();
        NodeId draining = new NodeId("node-0");
        List<PlacementNode> drained = current.nodes().stream().map(node ->
                node.nodeId().equals(draining)
                        ? new PlacementNode(CLUSTER, node.nodeId(), NodePlacementState.DRAINING,
                                node.currentLoad(), null) : node).toList();
        PlacementPlan after = planner.plan(new PlacementInput(CLUSTER, drained,
                current.groups(), PlacementPolicy.DEFAULT));
        assertTrue(after.targets().values().stream().noneMatch(target ->
                target.nodes().contains(draining)));
        assertTrue(after.diagnostics().movement().removedNodes() > 0);
        assertEquals(before.targets().size(), after.targets().size());
        assertEquals(firstBefore, current.groups().get(0).current());
    }

    @Test
    void overloadedNodesMoveOnlyEnoughGroupsToImproveDistribution() {
        PlacementInput input = repeatedCurrentPlacement(10, 100);
        PlacementPlan plan = planner.plan(input);
        assertTrue(plan.diagnostics().targetDistribution().total().skew() <= 2);
        assertTrue(plan.diagnostics().targetDistribution().voters().skew() <= 2);
        assertTrue(plan.diagnostics().movement().addedNodes() > 0);
        assertTrue(plan.diagnostics().movement().addedNodes() < 400);
    }

    @Test
    void roleImbalanceImprovesWithoutMovingReplicaNodes() {
        PlacementInput input = repeatedCurrentPlacement(5, 100);
        PlacementPlan plan = planner.plan(input);
        assertEquals(0, plan.diagnostics().movement().addedNodes());
        assertEquals(0, plan.diagnostics().movement().removedNodes());
        assertTrue(plan.diagnostics().movement().roleChanges() > 0);
        assertTrue(plan.diagnostics().targetDistribution().voters().skew() <= 1);
        assertTrue(plan.diagnostics().targetDistribution().learners().skew() <= 1);
    }

    @Test
    void votersSpreadAcrossThreeKnownFailureDomains() {
        PlacementInput empty = emptyInput(6, 100);
        List<PlacementNode> zoned = new ArrayList<>();
        for (int index = 0; index < 6; index++) {
            PlacementNode node = empty.nodes().get(index);
            zoned.add(new PlacementNode(CLUSTER, node.nodeId(), node.state(), node.currentLoad(),
                    "zone-" + index / 2));
        }
        PlacementPlan plan = planner.plan(new PlacementInput(CLUSTER, zoned,
                empty.groups(), PlacementPolicy.DEFAULT));
        Map<NodeId, String> domains = new HashMap<>();
        zoned.forEach(node -> domains.put(node.nodeId(), node.failureDomain()));
        for (GroupPlacementTarget target : plan.targets().values()) {
            assertEquals(3, target.voters().stream().map(domains::get).distinct().count());
        }
        assertEquals(0, plan.diagnostics().voterDomainDegradedGroups());
        assertTrue(plan.diagnostics().failureDomainMetadataAvailable());
    }

    @Test
    void constrainedTwoDomainGroupReportsDegradedVoterDiversity() {
        PlacementInput empty = emptyInput(7, 2);
        List<PlacementNode> zoned = new ArrayList<>();
        for (int index = 0; index < 7; index++) {
            PlacementNode node = empty.nodes().get(index);
            String domain = index < 3 ? "zone-A" : index < 5 ? "zone-B" : "zone-C";
            zoned.add(new PlacementNode(CLUSTER, node.nodeId(), node.state(), node.currentLoad(),
                    domain));
        }
        Set<NodeId> allowed = Set.of(new NodeId("node-0"), new NodeId("node-1"),
                new NodeId("node-2"), new NodeId("node-3"), new NodeId("node-4"));
        GroupPlacementRequest constrained = new GroupPlacementRequest(
                new GroupId("group-0000"),
                CurrentGroupPlacement.empty(new GroupId("group-0000")),
                new PlacementConstraints(allowed, Set.of()));
        PlacementPlan plan = planner.plan(new PlacementInput(CLUSTER, zoned,
                List.of(constrained, empty.groups().get(1)), PlacementPolicy.DEFAULT));
        assertEquals(allowed, plan.targets().get(constrained.groupId()).nodes());
        assertEquals(1, plan.diagnostics().voterDomainDegradedGroups());
        assertTrue(plan.targets().get(empty.groups().get(1).groupId()).nodes()
                .stream().anyMatch(node -> node.value().equals("node-5")
                        || node.value().equals("node-6")));
    }

    @Test
    void unavailableAndDrainingNodesAreNeverTargeted() {
        PlacementInput empty = emptyInput(7, 3);
        List<PlacementNode> nodes = new ArrayList<>();
        for (int index = 0; index < empty.nodes().size(); index++) {
            PlacementNode node = empty.nodes().get(index);
            NodePlacementState state = index == 0 ? NodePlacementState.DRAINING
                    : index == 1 ? NodePlacementState.UNAVAILABLE
                    : NodePlacementState.ACTIVE;
            nodes.add(new PlacementNode(CLUSTER, node.nodeId(), state, node.currentLoad(), null));
        }
        PlacementPlan plan = planner.plan(new PlacementInput(CLUSTER, nodes,
                empty.groups(), PlacementPolicy.DEFAULT));
        for (GroupPlacementTarget target : plan.targets().values()) {
            assertFalse(target.nodes().contains(new NodeId("node-0")));
            assertFalse(target.nodes().contains(new NodeId("node-1")));
            assertEquals(5, target.nodes().size());
        }
    }

    @Test
    void targetSchemaDoesNotContainLeaderSelection() {
        Set<String> components = java.util.Arrays.stream(
                GroupPlacementTarget.class.getRecordComponents())
                .map(java.lang.reflect.RecordComponent::getName)
                .collect(java.util.stream.Collectors.toSet());
        assertEquals(Set.of("groupId", "voters", "learners"), components);
    }

    @Test
    void insufficientNodesAndUnsatisfiableGroupFailAtomically() {
        assertThrows(IllegalArgumentException.class, () -> new PlacementPolicy(3, 1));
        PlacementFailure insufficient = assertThrows(PlacementFailure.class,
                () -> planner.plan(emptyInput(4, 2)));
        assertEquals(PlacementFailure.Reason.INSUFFICIENT_ELIGIBLE_NODES,
                insufficient.reason());

        PlacementInput empty = emptyInput(6, 2);
        Set<NodeId> allowed = Set.of(new NodeId("node-0"), new NodeId("node-1"),
                new NodeId("node-2"), new NodeId("node-3"));
        GroupPlacementRequest impossible = new GroupPlacementRequest(
                new GroupId("group-0001"),
                CurrentGroupPlacement.empty(new GroupId("group-0001")),
                new PlacementConstraints(allowed, Set.of()));
        PlacementFailure failure = assertThrows(PlacementFailure.class,
                () -> planner.plan(new PlacementInput(CLUSTER, empty.nodes(),
                        List.of(empty.groups().get(0), impossible), PlacementPolicy.DEFAULT)));
        assertEquals(PlacementFailure.Reason.UNSATISFIABLE_PLACEMENT, failure.reason());
        assertEquals(impossible.groupId(), failure.groupId());
    }

    @Test
    void inconsistentCurrentLoadsFailInsteadOfDistortingBalance() {
        PlacementInput empty = emptyInput(5, 1);
        GroupId groupId = empty.groups().get(0).groupId();
        CurrentGroupPlacement current = new CurrentGroupPlacement(groupId,
                Set.of(new NodeId("node-0")), Set.of());
        PlacementInput inconsistent = new PlacementInput(CLUSTER, empty.nodes(),
                List.of(new GroupPlacementRequest(groupId, current,
                        PlacementConstraints.NONE)), PlacementPolicy.DEFAULT);
        PlacementFailure failure = assertThrows(PlacementFailure.class,
                () -> planner.plan(inconsistent));
        assertEquals(PlacementFailure.Reason.INVALID_INVENTORY, failure.reason());
    }

    @Test
    void inventoryRejectsNodeFromAnotherCluster() {
        PlacementInput input = emptyInput(5, 1);
        List<PlacementNode> nodes = new ArrayList<>(input.nodes());
        PlacementNode first = nodes.get(0);
        nodes.set(0, new PlacementNode(new ClusterId("other-cluster"), first.nodeId(),
                first.state(), first.currentLoad(), first.failureDomain()));
        assertThrows(IllegalArgumentException.class, () -> new PlacementInput(CLUSTER,
                nodes, input.groups(), PlacementPolicy.DEFAULT));
    }

    @Test
    void plannerDoesNotMutateActualMembershipOrInput() {
        PlacementInput empty = emptyInput(5, 1);
        GroupId groupId = empty.groups().get(0).groupId();
        GroupMembership actual = GroupMembership.bootstrap(GroupMembershipConfig.voters(
                Set.of(new NodeId("node-0"), new NodeId("node-1"), new NodeId("node-2"))));
        CurrentGroupPlacement current = new CurrentGroupPlacement(groupId,
                actual.configuration().voters(), Set.of());
        List<PlacementNode> inventory = new ArrayList<>();
        for (PlacementNode node : empty.nodes()) {
            inventory.add(new PlacementNode(CLUSTER, node.nodeId(), node.state(),
                    current.voters().contains(node.nodeId())
                            ? new NodeLoad(1, 0) : new NodeLoad(0, 0), null));
        }
        PlacementInput input = new PlacementInput(CLUSTER, inventory,
                List.of(new GroupPlacementRequest(groupId, current,
                        PlacementConstraints.NONE)), PlacementPolicy.DEFAULT);
        PlacementPlan plan = planner.plan(input);
        assertEquals(3, actual.configuration().voters().size());
        assertEquals(current, input.groups().get(0).current());
        assertEquals(5, plan.targets().get(groupId).nodes().size());
        assertFalse(actual.configuration().learners().contains(new NodeId("node-3")));
    }

    private static PlacementInput emptyInput(int nodeCount, int groupCount) {
        List<PlacementNode> nodes = new ArrayList<>();
        for (int index = 0; index < nodeCount; index++) {
            nodes.add(new PlacementNode(CLUSTER, new NodeId("node-" + index),
                    NodePlacementState.ACTIVE, new NodeLoad(0, 0), null));
        }
        List<GroupPlacementRequest> groups = new ArrayList<>();
        for (int index = 0; index < groupCount; index++) {
            groups.add(GroupPlacementRequest.newGroup(
                    new GroupId("group-%04d".formatted(index))));
        }
        return new PlacementInput(CLUSTER, nodes, groups, PlacementPolicy.DEFAULT);
    }

    private static PlacementInput withCurrent(PlacementInput inventory, PlacementPlan plan) {
        List<PlacementNode> nodes = inventory.nodes().stream().map(node ->
                new PlacementNode(CLUSTER, node.nodeId(), node.state(),
                        plan.diagnostics().targetDistribution().byNode().get(node.nodeId()),
                        node.failureDomain())).toList();
        List<GroupPlacementRequest> groups = plan.targets().values().stream().map(target ->
                new GroupPlacementRequest(target.groupId(),
                        new CurrentGroupPlacement(target.groupId(), target.voters(),
                                target.learners()), PlacementConstraints.NONE)).toList();
        return new PlacementInput(CLUSTER, nodes, groups, PlacementPolicy.DEFAULT);
    }

    private static PlacementInput repeatedCurrentPlacement(int nodeCount, int groupCount) {
        Set<NodeId> voters = Set.of(new NodeId("node-0"), new NodeId("node-1"),
                new NodeId("node-2"));
        Set<NodeId> learners = Set.of(new NodeId("node-3"), new NodeId("node-4"));
        List<PlacementNode> nodes = new ArrayList<>();
        for (int index = 0; index < nodeCount; index++) {
            NodeId nodeId = new NodeId("node-" + index);
            nodes.add(new PlacementNode(CLUSTER, nodeId, NodePlacementState.ACTIVE,
                    new NodeLoad(voters.contains(nodeId) ? groupCount : 0,
                            learners.contains(nodeId) ? groupCount : 0), null));
        }
        List<GroupPlacementRequest> groups = new ArrayList<>();
        for (int index = 0; index < groupCount; index++) {
            GroupId groupId = new GroupId("group-%04d".formatted(index));
            groups.add(new GroupPlacementRequest(groupId,
                    new CurrentGroupPlacement(groupId, voters, learners),
                    PlacementConstraints.NONE));
        }
        return new PlacementInput(CLUSTER, nodes, groups, PlacementPolicy.DEFAULT);
    }
}

package io.hyperraft.control.rebalance.plan;

import io.hyperraft.control.cluster.ControlInventory;
import io.hyperraft.control.placement.CurrentGroupPlacement;
import io.hyperraft.control.placement.GroupPlacementRequest;
import io.hyperraft.control.placement.GroupPlacementTarget;
import io.hyperraft.control.placement.NodeLoad;
import io.hyperraft.control.placement.PlacementConstraints;
import io.hyperraft.control.placement.PlacementFailure;
import io.hyperraft.control.placement.PlacementInput;
import io.hyperraft.control.placement.PlacementNode;
import io.hyperraft.control.placement.PlacementPlanner;
import io.hyperraft.control.placement.PlacementPolicy;
import io.hyperraft.core.governance.HostingVersion;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Builds an immutable, sampled preview by composing reads and the existing pure planner.
 *
 * <p>Every load-contributing Group is a dependency, even when only one Group is
 * selected. Missing evidence produces a non-executable draft with explicit
 * blockers. The builder owns no mutation, durable state or scheduling thread.
 */
public final class RebalancePlanBuilder {
    public static final String PLANNER_VERSION = "placement-v1";
    public static final String POLICY_VERSION = "3v2l-v1";
    private final ControlInventory inventory;
    private final RebalanceObserver observer;
    private final PlacementPlanner planner;

    public RebalancePlanBuilder(ControlInventory inventory, RebalanceObserver observer, PlacementPlanner planner) {
        this.inventory = Objects.requireNonNull(inventory);
        this.observer = Objects.requireNonNull(observer);
        this.planner = Objects.requireNonNull(planner);
    }

    public PreparedRebalancePlan preview(UUID planId, String principal, RebalancePlanRequest request,
                                         RebalanceReadBudget budget) {
        requireScope(request);
        String inventoryDigest = RebalanceInventoryFacts.digest(inventory);
        var versions = RebalanceInventoryFacts.nodes(inventory);
        var blockers = new ArrayList<String>();
        if (!inventory.completeGroupInventory()) {
            blockers.add("GROUP_INVENTORY_NOT_ATTESTED_COMPLETE");
        }
        try {
            observer.capabilities(new GroupId(request.groupIds().getFirst()), budget);
        } catch (RebalancePlanFailure | GovernedRpcFailure unavailable) {
            blockers.add("GOVERNED_CAPABILITIES_UNAVAILABLE");
        }
        var snapshots = new LinkedHashMap<GroupId, RebalanceSnapshot>();
        budget.observe();
        for (var group : inventory.groups()) {
            try {
                snapshots.put(group, observer.sample(group, budget));
            } catch (RebalancePlanFailure | GovernedRpcFailure unavailable) {
                blockers.add("GROUP_EVIDENCE_UNAVAILABLE:" + group.value());
            }
        }
        var groups = snapshots.values().stream().map(RebalanceSnapshot::dependency).toList();
        groups.stream().filter(group -> !group.hosted().containsAll(group.voters())
                || !group.hosted().containsAll(group.learners()))
                .forEach(group -> blockers.add("MEMBER_REPLICA_NOT_HOSTED:" + group.groupId()));
        var nodes = nodeDependencies(groups, snapshots, versions, blockers);
        if (!inventoryDigest.equals(RebalanceInventoryFacts.digest(inventory))) {
            blockers.add("LOCAL_INVENTORY_CHANGED_DURING_PREVIEW");
        }
        var dependencies = new PreparedRebalancePlan.Dependencies(inventoryDigest,
                inventory.completeGroupInventory(), groups, nodes);
        Map<GroupId, GroupPlacementTarget> placements = Map.of();
        if (snapshots.size() == inventory.groups().size()) {
            try {
                placements = planner.plan(input(request, groups, nodes)).targets();
            } catch (PlacementFailure unsatisfied) {
                blockers.add("PLACEMENT_" + unsatisfied.reason().name());
            }
        }
        var targets = new ArrayList<PreparedRebalancePlan.GroupTarget>();
        for (String group : request.groupIds()) {
            var before = groups.stream().filter(value -> value.groupId().equals(group)).findFirst().orElse(null);
            var placement = placements.get(new GroupId(group));
            List<String> voters = placement == null ? before == null ? List.of() : before.voters()
                    : ids(placement.voters());
            List<String> learners = placement == null ? before == null ? List.of() : before.learners()
                    : ids(placement.learners());
            var targetNodes = new HashSet<>(voters);
            targetNodes.addAll(learners);
            var hosted = before == null ? Set.<String>of() : Set.copyOf(before.hosted());
            var prepare = new HashSet<>(targetNodes);
            prepare.removeAll(hosted);
            if (!prepare.isEmpty() && (snapshots.get(new GroupId(group)) == null
                    || snapshots.get(new GroupId(group)).leader().genesis() == null)) {
                blockers.add("GENESIS_EVIDENCE_UNAVAILABLE:" + group);
            }
            var cleanup = new HashSet<>(hosted);
            cleanup.removeAll(targetNodes);
            var temporary = new HashSet<>(targetNodes);
            temporary.addAll(hosted);
            if (before != null && before.leader() != null && !voters.contains(before.leader())
                    && request.maxTransfersPerGroup() == 0) {
                blockers.add("LEADER_TRANSFER_PERMISSION_REQUIRED:" + group);
            }
            targets.add(new PreparedRebalancePlan.GroupTarget(group, voters, learners,
                    List.copyOf(prepare), List.copyOf(cleanup),
                    new PreparedRebalancePlan.TransferPermission(request.maxTransfersPerGroup(),
                            request.maxTransfersPerGroup() == 0 ? List.of() : RebalancePlanRequest.identities(voters)),
                    temporary.size(), request.maxTransfersPerGroup() == 0
                    ? "NO_PLANNED_TRANSFER" : "CONDITIONAL_SINGLE_ELECTION_PAUSE",
                    PreparedRebalancePlan.Estimate.unknown()));
        }
        long now = System.currentTimeMillis();
        return new PreparedRebalancePlan(1, planId, 1, inventory.clusterId().value(), principal,
                now, Math.addExact(now, request.executionBudget().ttlMillis()), request.groupIds(), request.groupIds(),
                PLANNER_VERSION, POLICY_VERSION, request.constraints(), dependencies, targets,
                RebalancePlanEffects.predict(dependencies, request.groupIds(), targets),
                request.executionBudget(), blockers.isEmpty()
                ? PreparedRebalancePlan.Eligibility.EXECUTABLE : PreparedRebalancePlan.Eligibility.DRAFT_BLOCKED,
                blockers.stream().distinct().toList());
    }

    private List<PreparedRebalancePlan.NodeDependency> nodeDependencies(
            List<PreparedRebalancePlan.GroupDependency> groups, Map<GroupId, RebalanceSnapshot> snapshots,
            Map<NodeId, String> versions, List<String> blockers) {
        var result = new ArrayList<PreparedRebalancePlan.NodeDependency>();
        for (var node : inventory.nodes().stream().sorted(java.util.Comparator.comparing(NodeId::value)).toList()) {
            HostingVersion version = null;
            long sampledAt = 0;
            for (var snapshot : snapshots.values()) {
                var observation = snapshot.nodes().get(node);
                if (version != null && !version.equals(observation.hosting().version())) {
                    blockers.add("HOSTING_CHANGED_DURING_PREVIEW:" + node.value());
                }
                version = observation.hosting().version();
                sampledAt = Math.max(sampledAt, snapshot.observedAt());
                if (observation.cleanupPending() || observation.hostingBlocked()) {
                    blockers.add("HOSTING_NOT_SETTLED:" + node.value());
                }
            }
            if (version == null) {
                blockers.add("HOSTING_VERSION_UNAVAILABLE:" + node.value());
            }
            result.add(new PreparedRebalancePlan.NodeDependency(node.value(), versions.get(node),
                    inventory.intents().state(node).name(), version,
                    groups.stream().filter(group -> group.voters().contains(node.value())).count(),
                    groups.stream().filter(group -> group.learners().contains(node.value())).count(),
                    groups.stream().filter(group -> group.hosted().contains(node.value())).count(),
                    sampledAt, snapshots.size() == inventory.groups().size()
                    ? "FRESH_COMPLETE_SCAN" : "PARTIAL_KNOWN_COUNTS"));
        }
        return List.copyOf(result);
    }

    private PlacementInput input(RebalancePlanRequest request, List<PreparedRebalancePlan.GroupDependency> groups,
                                 List<PreparedRebalancePlan.NodeDependency> nodes) {
        var constraints = new PlacementConstraints(nodeIds(request.constraints().allowedNodes()),
                nodeIds(request.constraints().excludedNodes()));
        var candidates = nodes.stream().map(node -> new PlacementNode(inventory.clusterId(),
                new NodeId(node.nodeId()), io.hyperraft.control.placement.NodePlacementState.valueOf(node.placementState()),
                new NodeLoad(node.voters(), node.learners()), null)).toList();
        var selected = groups.stream().filter(group -> request.groupIds().contains(group.groupId()))
                .map(group -> new GroupPlacementRequest(new GroupId(group.groupId()),
                        new CurrentGroupPlacement(new GroupId(group.groupId()),
                                nodeIds(group.voters()), nodeIds(group.learners())), constraints)).toList();
        return new PlacementInput(inventory.clusterId(), candidates, selected, PlacementPolicy.DEFAULT);
    }

    private void requireScope(RebalancePlanRequest request) {
        if (request.groupIds().stream().map(GroupId::new).anyMatch(group -> !inventory.contains(group))
                || !inventory.nodes().containsAll(nodeIds(request.constraints().allowedNodes()))
                || !inventory.nodes().containsAll(nodeIds(request.constraints().excludedNodes()))) {
            throw new RebalancePlanFailure(RebalancePlanFailure.Reason.NOT_FOUND);
        }
    }

    private static Set<NodeId> nodeIds(List<String> values) {
        return values.stream().map(NodeId::new).collect(Collectors.toSet());
    }

    private static List<String> ids(Set<NodeId> values) {
        return values.stream().map(NodeId::value).toList();
    }
}

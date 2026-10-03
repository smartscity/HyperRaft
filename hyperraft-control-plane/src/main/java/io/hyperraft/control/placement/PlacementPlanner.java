package io.hyperraft.control.placement;

import io.hyperraft.core.identity.GroupId;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Pure, synchronous calculation of one Cluster's desired Group locations.
 *
 * <p>The Planner retains no state between calls. It does not read topology,
 * contact Replicas, create workers, persist results, or execute migration.
 */
public final class PlacementPlanner {
    /**
     * Computes every Group target or fails atomically with a typed reason.
     *
     * <p>Input and output are immutable. The call uses only short-lived local
     * projected counts; no target is returned if any Group is unsatisfiable.
     */
    public PlacementPlan plan(PlacementInput input) {
        Objects.requireNonNull(input, "input");
        return new PlanningSession(input).plan();
    }

    private static final class PlanningSession {
        private final PlacementInput input;
        private final List<PlacementNode> eligible;
        private final List<GroupPlacementRequest> groups;
        private final ProjectedNodeLoads loads;
        private final PlacementCandidateSelector selector;
        private final PlacementDiagnosticsAccumulator diagnostics;
        private final Map<GroupId, GroupPlacementTarget> targets = new HashMap<>();

        PlanningSession(PlacementInput input) {
            this.input = input;
            eligible = input.nodes().stream().filter(PlacementNode::eligible)
                    .sorted(Comparator.comparing(node -> node.nodeId().value())).toList();
            if (eligible.size() < input.policy().replicaCount()) {
                throw new PlacementFailure(
                        PlacementFailure.Reason.INSUFFICIENT_ELIGIBLE_NODES,
                        null, eligible.size());
            }
            groups = input.groups().stream().sorted(
                    Comparator.comparing(group -> group.groupId().value())).toList();
            loads = new ProjectedNodeLoads(eligible);
            diagnostics = new PlacementDiagnosticsAccumulator(eligible);
            for (GroupPlacementRequest group : groups) {
                loads.removeCurrent(group.current());
            }
            int nodes = eligible.size();
            long voterSlots = loads.sum(PlacementRole.VOTER)
                    + (long) groups.size() * input.policy().voterCount();
            long learnerSlots = loads.sum(PlacementRole.LEARNER)
                    + (long) groups.size() * input.policy().learnerCount();
            long totalSlots = loads.totalSum()
                    + (long) groups.size() * input.policy().replicaCount();
            selector = new PlacementCandidateSelector(eligible, loads,
                    voterSlots / nodes, learnerSlots / nodes,
                    Math.ceilDiv(voterSlots, nodes), Math.ceilDiv(learnerSlots, nodes),
                    Math.ceilDiv(totalSlots, nodes));
        }

        PlacementPlan plan() {
            for (int index = 0; index < groups.size(); index++) {
                GroupPlacementRequest group = groups.get(index);
                GroupPlacementTarget target = selector.select(group, input.policy(),
                        groups.size() - index);
                targets.put(group.groupId(), target);
                diagnostics.record(group.current(), target);
            }
            PlacementDiagnostics result = new PlacementDiagnostics(eligible.size(),
                    groups.size(), (long) groups.size() * input.policy().replicaCount(),
                    loads.targetDistribution(), loads.projectedDistribution(),
                    diagnostics.movement(), diagnostics.domainMetadataAvailable(),
                    diagnostics.degradedVoterDomains(),
                    diagnostics.degradedReplicaDomains());
            return new PlacementPlan(targets, result);
        }
    }
}

package io.hyperraft.control.placement;

import io.hyperraft.core.identity.NodeId;
import java.util.HashMap;
import java.util.Map;

/**
 * Owns the mutable, call-local projected role counts and their invariants.
 *
 * <p>Requested Groups' current replicas are removed from inventory counts
 * before planning. Every selected target immediately adds its projected load.
 * This object never escapes a single {@link PlacementPlanner#plan} call.
 */
final class ProjectedNodeLoads {
    private static final class Counts {
        private long voters;
        private long learners;

        Counts(NodeLoad load) {
            voters = load.voters();
            learners = load.learners();
        }

        NodeLoad snapshot() {
            return new NodeLoad(voters, learners);
        }
    }

    private final Map<NodeId, Counts> projected = new HashMap<>();
    private final Map<NodeId, Counts> target = new HashMap<>();

    ProjectedNodeLoads(Iterable<PlacementNode> eligible) {
        for (PlacementNode node : eligible) {
            projected.put(node.nodeId(), new Counts(node.currentLoad()));
            target.put(node.nodeId(), new Counts(new NodeLoad(0, 0)));
        }
    }

    void removeCurrent(CurrentGroupPlacement current) {
        for (NodeId voter : current.voters()) {
            decrement(voter, PlacementRole.VOTER);
        }
        for (NodeId learner : current.learners()) {
            decrement(learner, PlacementRole.LEARNER);
        }
    }

    private void decrement(NodeId nodeId, PlacementRole role) {
        Counts count = projected.get(nodeId);
        if (count == null) {
            return;
        }
        if (role == PlacementRole.VOTER) {
            if (count.voters == 0) {
                throw new PlacementFailure(PlacementFailure.Reason.INVALID_INVENTORY, null,
                        projected.size());
            }
            count.voters--;
        } else {
            if (count.learners == 0) {
                throw new PlacementFailure(PlacementFailure.Reason.INVALID_INVENTORY, null,
                        projected.size());
            }
            count.learners--;
        }
    }

    void assign(NodeId nodeId, PlacementRole role) {
        add(projected.get(nodeId), role);
        add(target.get(nodeId), role);
    }

    private static void add(Counts counts, PlacementRole role) {
        if (role == PlacementRole.VOTER) {
            counts.voters = Math.addExact(counts.voters, 1);
        } else {
            counts.learners = Math.addExact(counts.learners, 1);
        }
    }

    long roleCount(NodeId nodeId, PlacementRole role) {
        Counts counts = projected.get(nodeId);
        return role == PlacementRole.VOTER ? counts.voters : counts.learners;
    }

    long totalCount(NodeId nodeId) {
        Counts counts = projected.get(nodeId);
        return counts.voters + counts.learners;
    }

    long sum(PlacementRole role) {
        return projected.values().stream().mapToLong(counts ->
                role == PlacementRole.VOTER ? counts.voters : counts.learners).sum();
    }

    long totalSum() {
        return projected.values().stream().mapToLong(counts ->
                counts.voters + counts.learners).sum();
    }

    NodeDistribution projectedDistribution() {
        return NodeDistribution.from(snapshot(projected));
    }

    NodeDistribution targetDistribution() {
        return NodeDistribution.from(snapshot(target));
    }

    private static Map<NodeId, NodeLoad> snapshot(Map<NodeId, Counts> counts) {
        Map<NodeId, NodeLoad> result = new HashMap<>();
        counts.forEach((nodeId, value) -> result.put(nodeId, value.snapshot()));
        return result;
    }
}

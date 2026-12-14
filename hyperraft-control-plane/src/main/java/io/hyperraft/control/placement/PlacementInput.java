package io.hyperraft.control.placement;

import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * One complete, immutable request to compute desired replicas in a Cluster.
 *
 * <p>Node current loads include the current replicas of requested Groups. The
 * Planner removes those counts before projecting new targets, so unrequested
 * Groups continue to contribute to load balance.
 */
public record PlacementInput(ClusterId clusterId, List<PlacementNode> nodes,
                             List<GroupPlacementRequest> groups, PlacementPolicy policy, PlacementTopology topology) {
    /**
     * Keeps the original caller-provided soft label behavior for unconfigured deployments.
     */
    public PlacementInput(ClusterId clusterId, List<PlacementNode> nodes,
                          List<GroupPlacementRequest> groups, PlacementPolicy policy) {
        this(clusterId, nodes, groups, policy, PlacementTopology.NONE);
    }

    public PlacementInput {
        Objects.requireNonNull(topology, "topology");
        Objects.requireNonNull(clusterId, "clusterId");
        Objects.requireNonNull(nodes, "nodes");
        Objects.requireNonNull(groups, "groups");
        Objects.requireNonNull(policy, "policy");
        nodes = List.copyOf(nodes);
        groups = List.copyOf(groups);
        Set<NodeId> nodeIds = new HashSet<>();
        for (PlacementNode node : nodes) {
            if (!clusterId.equals(node.clusterId())) {
                throw new IllegalArgumentException("inventory Node belongs to another Cluster");
            }
            if (!nodeIds.add(node.nodeId())) {
                throw new IllegalArgumentException("duplicate inventory Node");
            }
        }
        topology.validateNodes(nodeIds);
        Set<GroupId> groupIds = new HashSet<>();
        for (GroupPlacementRequest group : groups) {
            if (!groupIds.add(group.groupId())) {
                throw new IllegalArgumentException("duplicate Group placement request");
            }
        }
    }
}

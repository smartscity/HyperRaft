package io.hyperraft.control.placement;

import io.hyperraft.core.identity.NodeId;
import java.util.Objects;
import java.util.Set;

/**
 * Hard per-Group Node restrictions supplied by a Control Plane caller.
 *
 * <p>An empty allowed set means any eligible Node is allowed. Exclusions
 * always apply. Constraints never silently relax when capacity is insufficient.
 */
public record PlacementConstraints(Set<NodeId> allowedNodes, Set<NodeId> excludedNodes) {
    public static final PlacementConstraints NONE = new PlacementConstraints(Set.of(), Set.of());

    public PlacementConstraints {
        Objects.requireNonNull(allowedNodes, "allowedNodes");
        Objects.requireNonNull(excludedNodes, "excludedNodes");
        allowedNodes = Set.copyOf(allowedNodes);
        excludedNodes = Set.copyOf(excludedNodes);
    }

    public boolean allows(NodeId nodeId) {
        return (allowedNodes.isEmpty() || allowedNodes.contains(nodeId))
                && !excludedNodes.contains(nodeId);
    }
}

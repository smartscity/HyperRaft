package io.hyperraft.control.placement;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;

/**
 * The desired Nodes for exactly three Voters and two Learners of one Group.
 *
 * <p>This value contains no Leader selection or migration action.
 */
public record GroupPlacementTarget(GroupId groupId, Set<NodeId> voters,
                                   Set<NodeId> learners) {
    public GroupPlacementTarget {
        Objects.requireNonNull(groupId, "groupId");
        Objects.requireNonNull(voters, "voters");
        Objects.requireNonNull(learners, "learners");
        voters = Set.copyOf(voters);
        learners = Set.copyOf(learners);
        Set<NodeId> overlap = new HashSet<>(voters);
        overlap.retainAll(learners);
        if (voters.size() != 3 || learners.size() != 2 || !overlap.isEmpty()) {
            throw new IllegalArgumentException("target requires five distinct 3V+2L Nodes");
        }
    }

    public Set<NodeId> nodes() {
        Set<NodeId> nodes = new HashSet<>(voters);
        nodes.addAll(learners);
        return Set.copyOf(nodes);
    }
}

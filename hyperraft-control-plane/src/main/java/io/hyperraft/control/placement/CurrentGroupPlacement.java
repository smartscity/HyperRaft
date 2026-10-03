package io.hyperraft.control.placement;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;

/**
 * A read-only view of where a Group currently has replicas.
 *
 * <p>The caller may derive this view from actual Membership. The Planner never
 * changes it or treats it as the authoritative Raft configuration.
 */
public record CurrentGroupPlacement(GroupId groupId, Set<NodeId> voters,
                                    Set<NodeId> learners) {
    public CurrentGroupPlacement {
        Objects.requireNonNull(groupId, "groupId");
        Objects.requireNonNull(voters, "voters");
        Objects.requireNonNull(learners, "learners");
        voters = Set.copyOf(voters);
        learners = Set.copyOf(learners);
        Set<NodeId> overlap = new HashSet<>(voters);
        overlap.retainAll(learners);
        if (!overlap.isEmpty()) {
            throw new IllegalArgumentException("current placement roles overlap");
        }
    }

    public static CurrentGroupPlacement empty(GroupId groupId) {
        return new CurrentGroupPlacement(groupId, Set.of(), Set.of());
    }

    public Set<NodeId> nodes() {
        Set<NodeId> nodes = new HashSet<>(voters);
        nodes.addAll(learners);
        return Set.copyOf(nodes);
    }
}

package io.hyperraft.control.group;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.membership.model.GroupMembership;
import io.hyperraft.control.rebalance.ReplicaObservation;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Immutable current Group view from the Client administration boundary.
 *
 * <p>Membership and Leader are observed Raft state, not Control desired state.
 */
public record GroupView(GroupId groupId, GroupMembership membership,
                        NodeId leader, long term, long commitIndex,
                        long appliedIndex, Set<NodeId> hostedNodes,
                        boolean membershipChangeInProgress,
                        Map<NodeId, ReplicaObservation> replicas) {
    public GroupView {
        Objects.requireNonNull(groupId, "groupId");
        Objects.requireNonNull(membership, "membership");
        Objects.requireNonNull(hostedNodes, "hostedNodes");
        Objects.requireNonNull(replicas, "replicas");
        hostedNodes = Set.copyOf(hostedNodes);
        replicas = Map.copyOf(replicas);
        if (term < 0 || commitIndex < 0 || appliedIndex < 0
                || appliedIndex > commitIndex) {
            throw new IllegalArgumentException("invalid Group indices");
        }
    }

    public GroupView(GroupId groupId, GroupMembership membership,
                     NodeId leader, long commitIndex, Set<NodeId> hostedNodes,
                     boolean membershipChangeInProgress) {
        this(groupId, membership, leader, 0, commitIndex, 0,
                hostedNodes, membershipChangeInProgress, Map.of());
    }
}

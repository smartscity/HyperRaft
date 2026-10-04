package io.hyperraft.control.rebalance;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.membership.model.GroupMembership;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Immutable, short lived observation used to choose one safe migration action.
 *
 * <p>Membership is the effective Raft rule, including uncommitted configuration
 * entries. The commit index, current Leader, replica availability and Leader
 * progress are observations from their existing owners. A subsequent action
 * must obtain a new observation; retaining this value is never a recovery
 * mechanism.
 */
public record RebalanceObservation(GroupId groupId, GroupMembership membership,
                                   NodeId leader, long commitIndex, long term,
                                   long appliedIndex,
                                   boolean membershipChangeInProgress,
                                   Map<NodeId, ReplicaObservation> replicas) {
    public RebalanceObservation {
        Objects.requireNonNull(groupId, "groupId");
        Objects.requireNonNull(membership, "membership");
        Objects.requireNonNull(replicas, "replicas");
        if (commitIndex < 0 || term < 0 || appliedIndex < 0
                || appliedIndex > commitIndex) {
            throw new IllegalArgumentException("invalid Group indices");
        }
        Map<NodeId, ReplicaObservation> copy = new HashMap<>();
        replicas.forEach((id, observation) -> {
            if (id == null || observation == null || !id.equals(observation.nodeId())) {
                throw new IllegalArgumentException("Replica observation identity mismatch");
            }
            copy.put(id, observation);
        });
        replicas = Map.copyOf(copy);
    }

    public RebalanceObservation(GroupId groupId, GroupMembership membership,
                                NodeId leader, long commitIndex,
                                boolean membershipChangeInProgress,
                                Map<NodeId, ReplicaObservation> replicas) {
        this(groupId, membership, leader, commitIndex, 0, 0,
                membershipChangeInProgress, replicas);
    }

    /**
     * Returns the known Nodes actually hosting this Group's Replica.
     */
    public Set<NodeId> hostedNodes() {
        return replicas.values().stream()
                .filter(ReplicaObservation::hosted)
                .map(ReplicaObservation::nodeId)
                .collect(Collectors.toUnmodifiableSet());
    }

    /**
     * Returns a known Node observation, failing closed when inventory is incomplete.
     */
    public ReplicaObservation require(NodeId nodeId) {
        ReplicaObservation observation = replicas.get(nodeId);
        if (observation == null) {
            throw new RebalanceFailure(RebalanceFailure.Reason.INVALID_TARGET);
        }
        return observation;
    }
}

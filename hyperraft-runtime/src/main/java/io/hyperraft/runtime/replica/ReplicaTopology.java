package io.hyperraft.runtime.replica;

import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.membership.model.GroupMembership;
import java.util.Map;
import java.util.Objects;

/**
 * Immutable, validated membership-to-endpoint binding for one local replica.
 */
record ReplicaTopology(ClusterId clusterId, GroupId groupId, NodeId nodeId,
        GroupMembership membership, Map<NodeId, Endpoint> endpoints) {
    ReplicaTopology {
        Objects.requireNonNull(clusterId, "clusterId");
        Objects.requireNonNull(groupId, "groupId");
        Objects.requireNonNull(nodeId, "nodeId");
        Objects.requireNonNull(membership, "membership");
        endpoints = Map.copyOf(endpoints);
        if (!endpoints.keySet().containsAll(
                membership.configuration().participants())) {
            throw new IllegalArgumentException("incomplete bootstrap topology");
        }
    }

}

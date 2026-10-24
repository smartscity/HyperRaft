package io.hyperraft.core.leadership;

import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import java.util.Objects;

/**
 * Binds a Replica lifetime to its Cluster, Group and local Node.
 */
public record ReplicaIdentity(ClusterId clusterId, GroupId groupId,
                              NodeId nodeId, ReplicaIncarnation incarnation) {
    public ReplicaIdentity {
        Objects.requireNonNull(clusterId, "clusterId");
        Objects.requireNonNull(groupId, "groupId");
        Objects.requireNonNull(nodeId, "nodeId");
        Objects.requireNonNull(incarnation, "incarnation");
    }

    /**
     * Checks the immutable resource scope, without treating a NodeId as a lifetime.
     */
    public boolean contains(TransferTicket ticket) {
        return clusterId.equals(ticket.clusterId()) && groupId.equals(ticket.groupId());
    }

    /**
     * Checks that the trusted confirmation belongs to this local owner.
     */
    public boolean confirms(LeadershipConfirmation evidence) {
        return clusterId.equals(evidence.clusterId()) && groupId.equals(evidence.groupId())
                && nodeId.equals(evidence.leaderId()) && incarnation.equals(evidence.incarnation());
    }
}

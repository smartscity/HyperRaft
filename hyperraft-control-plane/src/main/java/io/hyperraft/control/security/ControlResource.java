package io.hyperraft.control.security;

import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import java.util.Objects;

/**
 * A stable Cluster, Node, or Group authorization scope.
 *
 * <p>Node and Group identities always include their Cluster, so grants cannot
 * silently cross a Cluster boundary.
 */
public sealed interface ControlResource permits ControlResource.Cluster,
        ControlResource.Node, ControlResource.Group {
    ClusterId clusterId();

    /**
     * Covers exactly one Cluster and its contained Nodes and Groups.
     */
    record Cluster(ClusterId clusterId) implements ControlResource {
        public Cluster {
            Objects.requireNonNull(clusterId, "clusterId");
        }
    }

    /**
     * Covers exactly one Node in one Cluster.
     */
    record Node(ClusterId clusterId, NodeId nodeId) implements ControlResource {
        public Node {
            Objects.requireNonNull(clusterId, "clusterId");
            Objects.requireNonNull(nodeId, "nodeId");
        }
    }

    /**
     * Covers exactly one Group in one Cluster.
     */
    record Group(ClusterId clusterId, GroupId groupId) implements ControlResource {
        public Group {
            Objects.requireNonNull(clusterId, "clusterId");
            Objects.requireNonNull(groupId, "groupId");
        }
    }
}

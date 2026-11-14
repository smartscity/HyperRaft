package io.hyperraft.transport.peer;

import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import java.util.Objects;

/**
 * Captures the existing peer envelope identity independently of its payload storage.
 *
 * <p>This immutable value adds no wire fields or lifetime. Request IDs retain their
 * existing nonnegative bound; protocol qualification remains owned by Runtime.
 */
public record PeerHeader(MessageType type, long requestId, ClusterId clusterId,
                         GroupId groupId, NodeId sourceNodeId) {
    public PeerHeader {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(clusterId, "clusterId");
        Objects.requireNonNull(groupId, "groupId");
        Objects.requireNonNull(sourceNodeId, "sourceNodeId");
        if (requestId < 0) {
            throw new IllegalArgumentException("requestId");
        }
    }
}

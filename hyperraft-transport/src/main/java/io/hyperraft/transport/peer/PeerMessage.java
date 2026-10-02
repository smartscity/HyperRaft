package io.hyperraft.transport.peer;

import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import java.util.Objects;

public record PeerMessage(
        MessageType type,
        long requestId,
        ClusterId clusterId,
        GroupId groupId,
        NodeId sourceNodeId,
        byte[] payload
) {
    public PeerMessage {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(clusterId, "clusterId");
        Objects.requireNonNull(groupId, "groupId");
        Objects.requireNonNull(sourceNodeId, "sourceNodeId");
        Objects.requireNonNull(payload, "payload");
        if (requestId < 0) {
            throw new IllegalArgumentException("requestId");
        }
        payload = payload.clone();
    }

    @Override
    public byte[] payload() {
        return payload.clone();
    }
}

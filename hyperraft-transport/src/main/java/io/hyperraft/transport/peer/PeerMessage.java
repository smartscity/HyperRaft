package io.hyperraft.transport.peer;

import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import java.nio.ByteBuffer;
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

    /**
     * Gives the owning envelope codec the immutable payload size without a copy.
     */
    int payloadLength() {
        return payload.length;
    }

    /**
     * Copies owned bytes into an envelope without exposing the internal array.
     */
    void writePayloadTo(ByteBuffer destination) {
        destination.put(payload);
    }
}

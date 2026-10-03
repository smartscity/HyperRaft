package io.hyperraft.transport.rpc;

import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import java.util.Objects;

/**
 * Logical write header and opaque payload, plus transport reply endpoint.
 */
public record WriteRequest(long requestId, ClusterId clusterId, GroupId groupId,
                           Endpoint replyEndpoint, byte[] commandPayload) {
    public WriteRequest {
        if (requestId < 1) throw new IllegalArgumentException("requestId");
        Objects.requireNonNull(clusterId, "clusterId");
        Objects.requireNonNull(groupId, "groupId");
        Objects.requireNonNull(replyEndpoint, "replyEndpoint");
        Objects.requireNonNull(commandPayload, "commandPayload");
        commandPayload = commandPayload.clone();
    }

    @Override
    public byte[] commandPayload() {
        return commandPayload.clone();
    }
}

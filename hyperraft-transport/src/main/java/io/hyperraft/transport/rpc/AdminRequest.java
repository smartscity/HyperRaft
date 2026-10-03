package io.hyperraft.transport.rpc;

import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import java.util.Objects;

/**
 * Correlated control request addressed to one Node and one Group.
 */
public record AdminRequest(long requestId, ClusterId clusterId, GroupId groupId,
                           Endpoint replyEndpoint, AdminCommand command) {
    public AdminRequest {
        if (requestId < 1) {
            throw new IllegalArgumentException("requestId");
        }
        Objects.requireNonNull(clusterId, "clusterId");
        Objects.requireNonNull(groupId, "groupId");
        Objects.requireNonNull(replyEndpoint, "replyEndpoint");
        Objects.requireNonNull(command, "command");
    }
}

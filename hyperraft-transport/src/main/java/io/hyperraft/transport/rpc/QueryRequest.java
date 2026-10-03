package io.hyperraft.transport.rpc;

import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.query.ReadConsistency;
import java.util.Objects;

/**
 * Logical Query header, consistency, and opaque payload.
 */
public record QueryRequest(long requestId, ClusterId clusterId, GroupId groupId,
                           Endpoint replyEndpoint, ReadConsistency consistency,
                           long timeoutNanos, byte[] queryPayload) {
    public QueryRequest {
        if (requestId < 1) throw new IllegalArgumentException("requestId");
        Objects.requireNonNull(clusterId, "clusterId");
        Objects.requireNonNull(groupId, "groupId");
        Objects.requireNonNull(replyEndpoint, "replyEndpoint");
        Objects.requireNonNull(consistency, "consistency");
        if (timeoutNanos < 1) throw new IllegalArgumentException("timeoutNanos");
        queryPayload = Objects.requireNonNull(queryPayload, "queryPayload").clone();
    }

    @Override public byte[] queryPayload() { return queryPayload.clone(); }
}

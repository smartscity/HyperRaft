package io.hyperraft.transport.rpc;

import io.hyperraft.core.identity.NodeId;
import java.util.Objects;

/**
 * A result is present only for SUCCESS.
 */
public record QueryResponse(long requestId, QueryStatus status, NodeId leaderHint,
                            byte[] resultPayload) {
    public QueryResponse {
        if (requestId < 1) throw new IllegalArgumentException("requestId");
        Objects.requireNonNull(status, "status");
        resultPayload = Objects.requireNonNull(resultPayload, "resultPayload").clone();
        if (status != QueryStatus.SUCCESS && resultPayload.length != 0) {
            throw new IllegalArgumentException("failed Query cannot carry result");
        }
    }

    @Override public byte[] resultPayload() { return resultPayload.clone(); }

    public static QueryResponse failure(long requestId, QueryStatus status, NodeId hint) {
        if (status == QueryStatus.SUCCESS) throw new IllegalArgumentException("SUCCESS");
        return new QueryResponse(requestId, status, hint, new byte[0]);
    }
}

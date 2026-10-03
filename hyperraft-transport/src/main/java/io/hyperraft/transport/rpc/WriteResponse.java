package io.hyperraft.transport.rpc;

import io.hyperraft.core.identity.NodeId;
import java.util.Objects;

/**
 * Response correlation and outcome; success fields are valid only for SUCCESS.
 */
public record WriteResponse(long requestId, WriteStatus status, NodeId leaderHint,
                            long logIndex, long term) {
    public WriteResponse {
        if (requestId < 1) throw new IllegalArgumentException("requestId");
        Objects.requireNonNull(status, "status");
        if (status == WriteStatus.SUCCESS && (logIndex < 1 || term < 1)) {
            throw new IllegalArgumentException("successful write requires index and term");
        }
    }

    public static WriteResponse failure(long requestId, WriteStatus status, NodeId hint) {
        if (status == WriteStatus.SUCCESS) throw new IllegalArgumentException("SUCCESS");
        return new WriteResponse(requestId, status, hint, 0, 0);
    }
}

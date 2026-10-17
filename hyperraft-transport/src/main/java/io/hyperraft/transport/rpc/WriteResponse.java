package io.hyperraft.transport.rpc;

import io.hyperraft.core.identity.NodeId;
import java.util.Objects;

/**
 * Response correlation and outcome; success fields are valid only for SUCCESS.
 */
public record WriteResponse(long requestId, WriteStatus status, NodeId leaderHint,
                            long logIndex, long term, byte[] body) {
    public WriteResponse {
        Objects.requireNonNull(body, "body");
        if (body.length > WriteRpcCodec.MAX_RESULT_BYTES || (status != WriteStatus.SUCCESS && body.length != 0)) {
            throw new IllegalArgumentException("invalid result body");
        }
        body = body.clone();
        if (requestId < 1) throw new IllegalArgumentException("requestId");
        Objects.requireNonNull(status, "status");
        if (status == WriteStatus.SUCCESS && (logIndex < 1 || term < 1)) {
            throw new IllegalArgumentException("successful write requires index and term");
        }
    }

    @Override
    public byte[] body() {
        return body.clone();
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof WriteResponse response && requestId == response.requestId
                && status == response.status && Objects.equals(leaderHint, response.leaderHint)
                && logIndex == response.logIndex && term == response.term
                && java.util.Arrays.equals(body, response.body);
    }

    @Override
    public int hashCode() {
        return Objects.hash(requestId, status, leaderHint, logIndex, term, java.util.Arrays.hashCode(body));
    }

    public static WriteResponse failure(long requestId, WriteStatus status, NodeId hint) {
        if (status == WriteStatus.SUCCESS) throw new IllegalArgumentException("SUCCESS");
        return new WriteResponse(requestId, status, hint, 0, 0, new byte[0]);
    }
}

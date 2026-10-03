package io.hyperraft.transport.rpc;

import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.membership.model.CommittedRemoval;
import java.util.Objects;

/**
 * Correlated control outcome with one optional typed observation.
 */
public record AdminResponse(long requestId, AdminStatus status, NodeId leaderHint,
                            AdminNodeView nodeView, CommittedRemoval removal) {
    public AdminResponse {
        if (requestId < 1) {
            throw new IllegalArgumentException("requestId");
        }
        Objects.requireNonNull(status, "status");
        if (status != AdminStatus.SUCCESS && (nodeView != null || removal != null)) {
            throw new IllegalArgumentException("failure cannot carry success data");
        }
        if (nodeView != null && removal != null) {
            throw new IllegalArgumentException("ambiguous Admin result");
        }
    }

    public static AdminResponse success(long requestId) {
        return new AdminResponse(requestId, AdminStatus.SUCCESS, null, null, null);
    }

    public static AdminResponse failure(long requestId, AdminStatus status, NodeId hint) {
        if (status == AdminStatus.SUCCESS) {
            throw new IllegalArgumentException("SUCCESS");
        }
        return new AdminResponse(requestId, status, hint, null, null);
    }
}

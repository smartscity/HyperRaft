package io.hyperraft.transport.rpc;

import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.membership.model.CommittedRemoval;
import java.util.Objects;

/**
 * Correlated control outcome with one optional typed observation.
 */
public record AdminResponse(long requestId, AdminStatus status, NodeId leaderHint,
                            AdminNodeView nodeView, CommittedRemoval removal,
                            AdminSnapshotView snapshotView, AdminPayload payload,
                            AdminReason reason) {
    public AdminResponse {
        if (requestId < 1) {
            throw new IllegalArgumentException("requestId");
        }
        Objects.requireNonNull(status, "status");
        if (reason != null && status == AdminStatus.SUCCESS) {
            throw new IllegalArgumentException("success cannot carry a rejection reason");
        }
        if (status != AdminStatus.SUCCESS && (nodeView != null || removal != null
                || snapshotView != null || payload != null)) {
            throw new IllegalArgumentException("failure cannot carry success data");
        }
        if ((nodeView != null ? 1 : 0) + (removal != null ? 1 : 0)
                + (snapshotView != null ? 1 : 0) + (payload != null ? 1 : 0) > 1) {
            throw new IllegalArgumentException("ambiguous Admin result");
        }
    }

    public AdminResponse(long requestId, AdminStatus status, NodeId leaderHint,
                         AdminNodeView nodeView, CommittedRemoval removal,
                         AdminSnapshotView snapshotView, AdminPayload payload) {
        this(requestId, status, leaderHint, nodeView, removal, snapshotView, payload, null);
    }

    public AdminResponse(long requestId, AdminStatus status, NodeId leaderHint,
                         AdminNodeView nodeView, CommittedRemoval removal,
                         AdminSnapshotView snapshotView) {
        this(requestId, status, leaderHint, nodeView, removal, snapshotView, null);
    }

    public static AdminResponse observed(long requestId, AdminPayload payload) {
        return new AdminResponse(requestId, AdminStatus.SUCCESS, null, null,
                null, null, Objects.requireNonNull(payload));
    }

    public AdminResponse(long requestId, AdminStatus status, NodeId leaderHint,
                         AdminNodeView nodeView, CommittedRemoval removal) {
        this(requestId, status, leaderHint, nodeView, removal, null);
    }

    public static AdminResponse success(long requestId) {
        return new AdminResponse(requestId, AdminStatus.SUCCESS, null, null, null, null);
    }

    public static AdminResponse failure(long requestId, AdminStatus status, NodeId hint) {
        if (status == AdminStatus.SUCCESS) {
            throw new IllegalArgumentException("SUCCESS");
        }
        return new AdminResponse(requestId, status, hint, null, null, null);
    }

    public static AdminResponse rejected(long requestId, AdminStatus status, AdminReason reason) {
        return new AdminResponse(requestId, status, null, null, null, null, null,
                Objects.requireNonNull(reason));
    }
}

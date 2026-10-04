package io.hyperraft.transport.rpc;

import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.membership.model.GroupMembership;
import java.util.Map;
import java.util.Objects;

/**
 * One short-lived local Replica and Leader-progress observation.
 *
 * <p>An unhosted Node has no Membership, Leader, or match-index data. This
 * value never becomes a second durable Raft state model.
 */
public record AdminNodeView(NodeId nodeId, boolean hosted, boolean running,
                            GroupMembership membership,
                            boolean leader, NodeId leaderHint, long term,
                            long commitIndex, long appliedIndex,
                            boolean membershipChangeInProgress,
                            Map<NodeId, Long> matchIndices) {
    public AdminNodeView {
        Objects.requireNonNull(nodeId, "nodeId");
        matchIndices = Map.copyOf(Objects.requireNonNull(matchIndices, "matchIndices"));
        if (!hosted && (running || membership != null || leader || leaderHint != null
                || term != 0 || commitIndex != 0 || appliedIndex != 0
                || membershipChangeInProgress || !matchIndices.isEmpty())) {
            throw new IllegalArgumentException("unhosted Node cannot report Replica state");
        }
        if (hosted && (membership == null || term < 0 || commitIndex < 0
                || appliedIndex < 0 || appliedIndex > commitIndex)) {
            throw new IllegalArgumentException("hosted Node observation invalid");
        }
        if (matchIndices.values().stream().anyMatch(index -> index == null || index < -1)) {
            throw new IllegalArgumentException("invalid replication match index");
        }
    }

    public AdminNodeView(NodeId nodeId, boolean hosted, boolean running,
                         GroupMembership membership, boolean leader,
                         NodeId leaderHint, long term, long commitIndex,
                         boolean membershipChangeInProgress,
                         Map<NodeId, Long> matchIndices) {
        this(nodeId, hosted, running, membership, leader, leaderHint,
                term, commitIndex, 0, membershipChangeInProgress, matchIndices);
    }

    public static AdminNodeView unhosted(NodeId nodeId) {
        return new AdminNodeView(nodeId, false, false, null, false, null,
                0, 0, 0, false, Map.of());
    }
}

package io.hyperraft.core.leadership;

import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import java.util.Objects;
import java.util.UUID;

/**
 * Records one freshly correlated, current-term ReadIndex confirmation.
 *
 * <p>Only the trusted Runtime ReadIndex owner creates this evidence. It is
 * useful for its requesting recovery decision, not a reusable lease or a
 * guarantee that the Leader remains available after the response.
 */
public record LeadershipConfirmation(
        ClusterId clusterId, GroupId groupId, NodeId leaderId,
        ReplicaIncarnation incarnation, long term, long configurationLogIndex,
        String configurationDigest, long readIndex, UUID nonce) {
    public LeadershipConfirmation {
        Objects.requireNonNull(clusterId, "clusterId");
        Objects.requireNonNull(groupId, "groupId");
        Objects.requireNonNull(leaderId, "leaderId");
        Objects.requireNonNull(incarnation, "incarnation");
        Objects.requireNonNull(nonce, "nonce");
        if (term < 1 || configurationLogIndex < 0 || readIndex < configurationLogIndex
                || configurationDigest == null || !configurationDigest.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException("invalid leadership confirmation");
        }
    }

    /**
     * Reports whether this correlated confirmation fences the ticket's exact term.
     */
    public boolean fences(TransferTicket ticket) {
        return clusterId.equals(ticket.clusterId()) && groupId.equals(ticket.groupId())
                && term > ticket.sourceTerm();
    }
}

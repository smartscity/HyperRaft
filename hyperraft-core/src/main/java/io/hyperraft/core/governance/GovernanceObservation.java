package io.hyperraft.core.governance;

import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.leadership.LeadershipConfirmation;
import io.hyperraft.core.leadership.ReplicaIncarnation;
import io.hyperraft.core.membership.model.GroupMembership;
import io.hyperraft.core.membership.model.MembershipDigest;
import java.util.Objects;
import java.util.UUID;

/**
 * Fresh local catalog facts, optionally accompanied by a stable Raft quorum proof.
 *
 * <p>Hosting ownership is Node scoped; membership and its Replica lifetime remain
 * Group scoped. A missing quorum proof cannot be interpreted as a committed
 * configuration, and catalog recovery does not reconstruct old Raft operation history.
 */
public record GovernanceObservation(
        UUID authorityId, UUID nonce, ClusterId clusterId, GroupId groupId, NodeId nodeId,
        UUID nodeIncarnation, AdminStepVersions.Hosting hosting, HostingMutation lastMutation,
        boolean cleanupPending, boolean hostingBlocked, ReplicaIncarnation replicaIncarnation,
        GroupMembership membership, LeadershipConfirmation confirmation,
        io.hyperraft.core.membership.model.GroupMembershipConfig genesis) {
    public GovernanceObservation(
            UUID authorityId, UUID nonce, ClusterId clusterId, GroupId groupId, NodeId nodeId,
            UUID nodeIncarnation, AdminStepVersions.Hosting hosting, HostingMutation lastMutation,
            boolean cleanupPending, boolean hostingBlocked, ReplicaIncarnation replicaIncarnation,
            GroupMembership membership, LeadershipConfirmation confirmation) {
        this(authorityId, nonce, clusterId, groupId, nodeId, nodeIncarnation, hosting, lastMutation,
                cleanupPending, hostingBlocked, replicaIncarnation, membership, confirmation, null);
    }

    public GovernanceObservation {
        Objects.requireNonNull(authorityId);
        Objects.requireNonNull(nonce);
        Objects.requireNonNull(clusterId);
        Objects.requireNonNull(groupId);
        Objects.requireNonNull(nodeId);
        Objects.requireNonNull(nodeIncarnation);
        Objects.requireNonNull(hosting);
        if ((replicaIncarnation == null) != (membership == null)) {
            throw new IllegalArgumentException("partial local Replica evidence");
        }
        if (genesis != null && (membership == null || genesis.participants().size() > 256)) {
            throw new IllegalArgumentException("invalid genesis evidence");
        }
        if (membership != null && membership.configuration().participants().size() > 256) {
            throw new IllegalArgumentException("too many governed members");
        }
        if (lastMutation != null && lastMutation.publishedRevision() > hosting.version().catalogRevision()) {
            throw new IllegalArgumentException("hosting attribution exceeds current version");
        }
        if (confirmation != null && (membership == null
                || !confirmation.clusterId().equals(clusterId) || !confirmation.groupId().equals(groupId)
                || !confirmation.leaderId().equals(nodeId) || !confirmation.nonce().equals(nonce)
                || !confirmation.incarnation().equals(replicaIncarnation)
                || !confirmation.configurationDigest().equals(MembershipDigest.of(membership)))) {
            throw new IllegalArgumentException("configuration and quorum evidence disagree");
        }
    }
}

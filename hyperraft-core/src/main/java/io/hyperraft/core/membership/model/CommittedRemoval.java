package io.hyperraft.core.membership.model;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import java.util.Objects;

/**
 * One quorum-confirmed administrative precondition for local Replica removal.
 *
 * <p>The current Leader obtains a ReadIndex under a committed Stable
 * configuration before creating this value. It is an operation guard, never
 * a second Membership source of truth or a durable workflow step. The caller
 * carrying it must be trusted to preserve that Leader confirmation.
 */
public record CommittedRemoval(GroupId groupId, NodeId removedNode,
                               GroupMembership membership, long readIndex,
                               NodeId leader, long leaderTerm) {
    public CommittedRemoval {
        Objects.requireNonNull(groupId, "groupId");
        Objects.requireNonNull(removedNode, "removedNode");
        Objects.requireNonNull(membership, "membership");
        Objects.requireNonNull(leader, "leader");
        if (!(membership.configuration() instanceof StableMembership)
                || membership.configuration().participants().contains(removedNode)
                || !membership.isVoter(leader)
                || readIndex < membership.configurationLogIndex()
                || leaderTerm < 1) {
            throw new IllegalArgumentException("removal requires confirmed Stable Membership");
        }
    }
}

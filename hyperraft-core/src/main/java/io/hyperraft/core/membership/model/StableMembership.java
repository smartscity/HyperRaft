package io.hyperraft.core.membership.model;

import io.hyperraft.core.identity.NodeId;
import java.util.Set;

/**
 * One effective configuration requiring a strict voter majority.
 */
public record StableMembership(GroupMembershipConfig members)
        implements MembershipConfiguration {
    public StableMembership {
        java.util.Objects.requireNonNull(members, "members");
    }

    @Override
    public Set<NodeId> voters() {
        return members.voters();
    }

    @Override
    public Set<NodeId> learners() {
        return members.learners();
    }

    @Override
    public boolean hasQuorum(Set<NodeId> acknowledged) {
        return members.hasQuorum(acknowledged);
    }

    @Override
    public Set<NodeId> participants() {
        return members.participants();
    }
}

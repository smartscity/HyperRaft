package io.hyperraft.core.membership.model;

import io.hyperraft.core.identity.NodeId;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;

/**
 * Transitional configuration requiring both old and new voter majorities.
 */
public record JointMembership(GroupMembershipConfig previous, GroupMembershipConfig next)
        implements MembershipConfiguration {
    public JointMembership {
        Objects.requireNonNull(previous, "previous");
        Objects.requireNonNull(next, "next");
        if (previous.equals(next) || previous.voters().equals(next.voters())) {
            throw new IllegalArgumentException("Joint membership requires a voter change");
        }
    }

    @Override
    public Set<NodeId> voters() {
        Set<NodeId> all = new HashSet<>(previous.voters());
        all.addAll(next.voters());
        return Set.copyOf(all);
    }

    @Override
    public Set<NodeId> learners() {
        Set<NodeId> all = new HashSet<>(previous.learners());
        all.addAll(next.learners());
        all.removeAll(voters());
        return Set.copyOf(all);
    }

    @Override
    public boolean hasQuorum(Set<NodeId> acknowledged) {
        return previous.hasQuorum(acknowledged) && next.hasQuorum(acknowledged);
    }

    @Override
    public Set<NodeId> participants() {
        Set<NodeId> all = new HashSet<>(previous.participants());
        all.addAll(next.participants());
        return Set.copyOf(all);
    }
}

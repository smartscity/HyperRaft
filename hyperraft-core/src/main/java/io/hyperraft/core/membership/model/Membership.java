package io.hyperraft.core.membership.model;

import io.hyperraft.core.identity.NodeId;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;

public final class Membership {
    private final long configurationLogIndex;
    private final Set<Member> currentMembers;

    private Membership(long configurationLogIndex, Set<Member> currentMembers) {
        this.configurationLogIndex = configurationLogIndex;
        this.currentMembers = currentMembers;
    }

    public static Membership stable(long configurationLogIndex, Set<Member> members) {
        if (configurationLogIndex < 0) {
            throw new IllegalArgumentException("configurationLogIndex");
        }
        Objects.requireNonNull(members, "members");
        if (members.isEmpty() || members.stream().noneMatch(member -> member.role() == MembershipRole.VOTER)) {
            throw new IllegalArgumentException("membership must contain voters");
        }
        Set<NodeId> ids = new HashSet<>();
        for (Member member : members) {
            Objects.requireNonNull(member, "member");
            if (!ids.add(member.nodeId())) {
                throw new IllegalArgumentException("membership requires distinct members");
            }
        }
        return new Membership(configurationLogIndex, Set.copyOf(members));
    }

    public long configurationLogIndex() {
        return configurationLogIndex;
    }

    public Set<Member> currentMembers() {
        return currentMembers;
    }

    public boolean isVoter(NodeId nodeId) {
        return currentMembers.contains(new Member(nodeId, MembershipRole.VOTER));
    }

    /**
     * Returns whether this node is present in the bootstrap configuration.
     */
    public boolean contains(NodeId nodeId) {
        return currentMembers.stream().anyMatch(member -> member.nodeId().equals(nodeId));
    }

    /**
     * Converts this bootstrap-only compatibility value to the effective model.
     */
    public GroupMembership asGroupMembership() {
        return new GroupMembership(new StableMembership(new GroupMembershipConfig(
                currentMembers.stream().filter(member -> member.role() == MembershipRole.VOTER)
                        .map(Member::nodeId).collect(java.util.stream.Collectors.toSet()),
                currentMembers.stream().filter(member -> member.role() == MembershipRole.LEARNER)
                        .map(Member::nodeId).collect(java.util.stream.Collectors.toSet()))),
                configurationLogIndex);
    }
}

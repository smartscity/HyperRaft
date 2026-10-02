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
        if (members.isEmpty()) {
            throw new IllegalArgumentException("membership must contain voters");
        }
        Set<NodeId> ids = new HashSet<>();
        for (Member member : members) {
            Objects.requireNonNull(member, "member");
            if (member.role() != MembershipRole.VOTER || !ids.add(member.nodeId())) {
                throw new IllegalArgumentException("membership requires distinct voters");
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
}

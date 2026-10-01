# Membership

```java
public enum MembershipState {
    STABLE,
    JOINT
}

public enum MemberRole {
    VOTER,
    LEARNER
}

public enum MembershipChangeType {
    ADD_MEMBER,
    REMOVE_MEMBER,
    PROMOTE_TO_VOTER,
    DEMOTE_TO_LEARNER
}

public record MembershipChange(
        MembershipChangeType type,
        NodeId nodeId
) {}

public record Member(
        NodeId nodeId,
        MemberRole role
) {}

public final class Membership {
    public static Membership stable(
            long configurationLogIndex,
            Set<Member> currentMembers);

    public static Membership joint(
            long configurationLogIndex,
            Set<Member> currentMembers,
            Set<Member> nextMembers);

    public MembershipState state();
    public long configurationLogIndex();
    public Set<Member> currentMembers();
    public Set<Member> nextMembers();

    public boolean isStable();
    public boolean isJoint();

    public Optional<Member> currentMember(NodeId nodeId);
    public Optional<Member> nextMember(NodeId nodeId);
}
```

`MembershipChange` and `MembershipChangeType` belong to `io.hyperraft.core.membership`; Consensus validates and applies changes using these shared values.

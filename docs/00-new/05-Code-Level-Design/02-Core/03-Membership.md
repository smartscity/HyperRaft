# Membership

```java
// io.hyperraft.core.membership.model
public enum MembershipState {
    STABLE,
    JOINT
}

public enum MemberRole {
    VOTER,
    LEARNER
}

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

```java
// io.hyperraft.core.membership.command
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
```

`membership.model` describes the current configuration. `membership.command` describes a requested change. Consensus validates and applies these Core values without redefining them.

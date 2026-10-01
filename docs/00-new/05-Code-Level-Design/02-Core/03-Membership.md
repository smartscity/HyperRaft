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

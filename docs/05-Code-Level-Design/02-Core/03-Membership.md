# Membership

```java
// io.hyperraft.core.membership.model
public enum MembershipState {
    STABLE,
    JOINT
}

public enum MembershipRole {
    VOTER,
    LEARNER
}

public record Member(
        NodeId nodeId,
        MembershipRole role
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

`MembershipRole` is a Group Membership qualification: `VOTER` participates in elections and quorum; `LEARNER` replicates the log but cannot vote or count toward quorum. It is distinct from the Group-local runtime `ReplicaRole`. A VOTER Replica can be FOLLOWER or LEADER; a LEARNER Member runs as a LEARNER Replica. During a JOINT transition, eligibility and quorum use the applicable effective old/new configurations.

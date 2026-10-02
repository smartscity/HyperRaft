# Leadership

```java
public enum ReplicaRole {
    FOLLOWER,
    LEADER,
    LEARNER
}

public record LeadershipState(
        long term,
        ReplicaRole role,
        NodeId leaderId
) {}

public enum LeadershipDecision {
    STAY,
    BECOME_FOLLOWER,
    BECOME_LEADER,
    BECOME_LEARNER
}
```

`ReplicaRole` describes only the Group-local running Replica. A `MembershipRole.VOTER` may run as FOLLOWER or LEADER; a `MembershipRole.LEARNER` runs as LEARNER and never becomes Leader. Formal candidacy is tracked by `ElectionState`, not by an additional Replica role.

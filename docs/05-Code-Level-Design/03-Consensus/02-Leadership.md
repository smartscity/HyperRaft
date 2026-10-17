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

## Leadership Transfer

The Leader's `LeadershipTransferFlow` accepts one bounded transfer to a
retained Voter under a committed Stable configuration. It waits until the
existing replication progress for that target reaches the Leader's fixed log
barrier, then sends `TimeoutNow(term, barrierIndex)` over the peer transport.
The target accepts it only from its observed Leader at the same term, while it
is a Voter under committed Stable Membership and its local log reaches the
barrier. `ElectionFlow` persists the higher term and self-vote before sending
formal Vote requests. Quorum and election remain with existing Raft owners.

The transfer future completes only after the former Leader observes the
target as actual Leader. A failed send, timeout, different elected Leader, or
shutdown fails the transient request without changing Membership. Callers
reconcile an ambiguous result by reading current leadership. This mechanism
does not choose or pin a permanent Leader for Placement.

# Leadership

```java
public enum ReplicaRole {
    FOLLOWER,
    CANDIDATE,
    LEADER
}

public record LeadershipState(
        long term,
        ReplicaRole role,
        NodeId leaderId
) {}

public enum LeadershipDecision {
    STAY,
    BECOME_FOLLOWER,
    BECOME_CANDIDATE,
    BECOME_LEADER
}
```

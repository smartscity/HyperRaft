# Read

```java
public record ReadBarrier(
        GroupId groupId,
        long term,
        long readIndex
) {}

public enum ReadDecision {
    ACCEPT,
    REJECT_NOT_LEADER,
    REJECT_TERM_CHANGED,
    REJECT_QUORUM_NOT_CONFIRMED
}

public interface ReadBarrierPolicy {
    ReadDecision validate(
            LeadershipState leadership,
            Membership membership,
            Set<NodeId> acknowledgements);
}
```

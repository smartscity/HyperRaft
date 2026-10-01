# Leader

```java
public record Replication(
        long term,
        NodeId leaderId,
        long prevLogIndex,
        long prevLogTerm,
        List<LogEntry> entries,
        long leaderCommit
) {}

public record ReplicationResult(
        long term,
        boolean accepted,
        long matchIndex,
        LogConflict conflict
) {}

public interface LeaderReplication {
    Replication next(
            ReplicationProgress progress,
            long leaderCommit);
}
```

`leaderId` is part of `Replication`; the request header uses Core `GroupScope` for `clusterId` and `groupId`. Runtime/Transport selects the target Endpoint outside the header.

`ReplicationProgress` identifies the target follower and its current replication position, so a separate `ReplicationPlan` is not required.

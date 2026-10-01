# Leader

```java
public record Replication(
        long term,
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

`leaderId` and `groupId` are carried by `MessageHeader`.

`ReplicationProgress` identifies the target follower and its current replication position, so a separate `ReplicationPlan` is not required.
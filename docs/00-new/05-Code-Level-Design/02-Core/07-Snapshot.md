# Snapshot

```java
public record Snapshot(
        SnapshotId snapshotId,
        GroupId groupId,
        long lastIncludedIndex,
        long lastIncludedTerm
) {}
```

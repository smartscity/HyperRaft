# Segment / Recovery

The `Segment`, `SegmentIndex`, and `RecoveryScanner` sketch below is a future
segmented-storage design. The current file adapter stores one atomic log image;
the active no-snapshot replay contract is owned by
[Runtime Recovery](../08-Runtime/04-Snapshot-Sink-Recovery.md). Do not implement
the snapshot field in this future sketch as part of restart/replay MVP.

```java
final class Segment {

    long baseIndex();

    long lastIndex();

    long createdAt();
}

final class SegmentIndex {

    long offset(long logIndex);
}

public interface RecoveryScanner {

    RecoveryResult recover(GroupId groupId);
}

public record RecoveryResult(
        RaftMetadata metadata,
        long firstLogIndex,
        long lastLogIndex,
        Snapshot snapshot
) {}
```

`segment.*` is internal implementation detail.

`Snapshot` uses the Core domain type from `io.hyperraft.core.snapshot`.

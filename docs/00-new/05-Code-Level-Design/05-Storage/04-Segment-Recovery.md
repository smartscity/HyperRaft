# Segment / Recovery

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
# Progress / Conflict

```java
public record ReplicationProgress(
        NodeId nodeId,
        long nextIndex,
        long matchIndex
) {}

public final class ReplicationProgressTracker {

    public ReplicationProgress progress(NodeId nodeId);

    public void advance(
            NodeId nodeId,
            long matchIndex);

    public void rewind(
            NodeId nodeId,
            long nextIndex);
}

public record LogConflict(
        long conflictIndex,
        long conflictTerm
) {}

public interface ConflictResolver {

    long nextIndex(
            LogConflict conflict,
            Log log);
}
```
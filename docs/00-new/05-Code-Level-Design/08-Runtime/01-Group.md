# Group Runtime

```java
public final class GroupRuntime {

    public GroupId groupId();

    public CompletionStage<WriteResult> write(
            Command command);

    public <R> CompletionStage<R> read(
            Query<R> query,
            ReadConsistency consistency);

    public CompletionStage<Void> changeMembership(
            MembershipChange change);

    public CompletionStage<Snapshot> snapshot();
}

interface WriteFlow {

    CompletionStage<WriteResult> execute(
            Command command);
}

interface ReadFlow {

    <R> CompletionStage<R> execute(
            Query<R> query,
            ReadConsistency consistency);
}

interface MembershipChangeFlow {

    CompletionStage<Void> execute(
            MembershipChange change);
}

public enum ReadConsistency {
    LINEARIZABLE,
    FOLLOWER
}

public record WriteResult(
        long logIndex,
        long term
) {}
```

`GroupRuntime` delegates Group-level behavior to:

```text
WriteFlow
ReadFlow
MembershipChangeFlow
SnapshotCoordinator
```

`LINEARIZABLE` represents linearizable reads.

`FOLLOWER` allows follower reads and may return stale state.

`GroupRuntimeContext`, `LinearizableReadFlow`, `FollowerReadFlow`, and `SnapshotFlow` are not retained.
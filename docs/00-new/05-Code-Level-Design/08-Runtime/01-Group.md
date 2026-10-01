# Group Runtime

```java
import io.hyperraft.core.membership.command.MembershipChange;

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

`ReadConsistency` is imported from `io.hyperraft.core.query`; `MembershipChange` is imported from `io.hyperraft.core.membership.command`. Runtime does not define either shared API type.

`GroupRuntimeContext`, `LinearizableReadFlow`, `FollowerReadFlow`, and `SnapshotFlow` are not retained.

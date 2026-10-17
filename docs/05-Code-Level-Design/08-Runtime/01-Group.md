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

For `LINEARIZABLE` reads, `ReadFlow` uses the internal [ReadIndexService](06-Read-Index.md) to batch compatible quorum confirmations, then waits for StateAgent apply progress. `LOCAL` reads bypass that barrier.

`LINEARIZABLE` represents linearizable reads.

`LOCAL` reads the StateMachine of a Replica hosted by the current Node and may return stale state. An unhosted Group returns `GROUP_NOT_HOSTED`; this path does not create a Replica or query another Node.

`ReadConsistency` is imported from `io.hyperraft.core.query`; `MembershipChange` is imported from `io.hyperraft.core.membership.command`. Runtime does not define either shared API type.

`GroupRuntimeContext`, `LinearizableReadFlow`, `FollowerReadFlow`, and `SnapshotFlow` are not retained.

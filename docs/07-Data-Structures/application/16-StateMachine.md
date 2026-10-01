# StateMachine

**Purpose and usage.** The sole business integration object for one local Group replica. **Package:** `api.application`; **module:** `hyperraft-api`. Each instance owns its private mutable business state. `StateAgent` alone invokes its lifecycle, ordered Apply, safe Query and capture/restore methods. See [registration](../../14-Code-Level-Design/03-Public-API.md), [StateSnapshot](../snapshot/21-StateSnapshot.md), [write flow](../../flows/02-Write-Commit-Apply-Flow.md) and [read flow](../../flows/03-Read-Flow.md).

```java
public interface StateMachine extends AutoCloseable {
    void initialize();
    void apply(Command<?> command);
    Result<?> query(Query<?> query);
    StateSnapshot capture(SnapshotPosition position) throws SnapshotException;
    void restore(SnapshotReader reader) throws SnapshotException;
    @Override void close();
}
```

The registered `Supplier<? extends StateMachine>` creates a **new** object for each local Group replica; construction and `initialize()` are different steps. Registration rejects the same object identity being assigned to two local Groups; business implementations must also avoid sharing private mutable backing state through static fields or captured references. `initialize()` runs exactly once on the StateAgent owner before either fresh service or restore. It initializes empty internal state and resources but does not mark the Group ready. If there is a verified snapshot, `restore` replaces the initialized state from a prevalidated bounded reader; then StateAgent replays only the proven committed suffix. No service is exposed until recovery and protocol readiness succeed. Construction, initialization or restore failure closes any created instance exactly once, releases owned resources, and leaves the Group unavailable. Election does not recreate the instance.

`apply` returns `void`, mutates only this instance's state and is deterministic over captured input. Expected business branches become deterministic state and, when configured, events. An unhandled exception isolates the Group because arbitrary Java mutations cannot be rolled back. `query` is read-only, cannot emit, and returns business `Result<?>`, distinct from communication `Response<T>`; the result must become caller-owned before another Apply mutates state. No method reads wall clock, randomness or network state unless represented as an approved deterministic input.

A business constructor may retain the stable Group-local `EventEmitter` supplied to the registration callback. StateAgent opens a bounded Apply scope around `apply`; emitting during `initialize`, `query`, `capture`, `restore`, `close`, from another owner, or outside that scope fails. Online and replay use the same event profile. There is no `EventEmitter` method argument.

`capture(position)` runs only at the StateAgent's finalized applied position, with no pending Apply/event finalization or install. It returns an independently owned stable [StateSnapshot](../snapshot/21-StateSnapshot.md); it performs no disk/network I/O or long encoding. `restore` also performs no blocking disk/network I/O. StateAgent calls `close()` once after all snapshot handles that depend on this instance have been released; `close()` releases private state and resources. A failed close is reported without treating the Group as serving. MVP0 activates fresh initialization and Apply; the same public interface retains inactive Query/Snapshot/Recovery methods for later phases.

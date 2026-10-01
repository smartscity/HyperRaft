# StateMachine

**Purpose and usage.** The sole business integration object for one local Group replica. **Package:** `api.application`; **module:** `hyperraft-api`. Each instance owns its private mutable business state. `StateAgent` alone invokes its lifecycle, ordered Apply, safe Query and capture/restore methods. See [registration](../../14-Code-Level-Design/03-Public-API.md), [Snapshot](../snapshot/20-Snapshot.md), [write flow](../../flows/02-Write-Commit-Apply-Flow.md) and [read flow](../../flows/03-Read-Flow.md).

```java
public interface StateMachine extends AutoCloseable {
    void initialize();
    void apply(Command<?> command);
    Result<?> query(Query<?> query);
    Snapshot capture();
    void restore(Snapshot snapshot);
    @Override void close();
}
```

The registered `Supplier<? extends StateMachine>` creates a **new** object for each local Group replica; construction and `initialize()` are different steps. Registration rejects the same object identity being assigned to two local Groups; business implementations must also avoid sharing private mutable backing state through static fields or captured references. `initialize()` runs exactly once on the StateAgent owner before either fresh service or restore. It initializes empty internal state and resources but does not mark the Group ready. If there is a verified snapshot, `restore` replaces the initialized state from a prevalidated bounded reader; then StateAgent replays only the proven committed suffix. No service is exposed until recovery and protocol readiness succeed. Construction, initialization or restore failure closes any created instance exactly once, releases owned resources, and leaves the Group unavailable. Election does not recreate the instance.

`apply` returns `void`, mutates only this instance's state and is deterministic over captured input. Expected business branches become deterministic state. An unhandled exception isolates the Group because arbitrary Java mutations cannot be rolled back. `query` is read-only and returns business `Result<?>`, distinct from communication `Response<T>`; the result must become caller-owned before another Apply mutates state. No method reads wall clock, randomness or network state unless represented as an approved deterministic input.

The business object neither publishes output nor receives an output facade through its constructor or `initialize()`. After a committed `apply` returns normally, StateAgent forms one internal output from the frozen Command type and content, Group and log position. A normal `void` return proves only that the invocation completed; it cannot reveal an accepted/rejected business branch. Sink routing and replay use this runtime output, never a follow-up `query` or a business mapping callback. See [delivery design](../../14-Code-Level-Design/18-Event-Sink-Replay.md).

`capture()` runs only after StateAgent freezes its finalized applied boundary, with no pending Apply/output finalization or install. It returns a stable business-only [Snapshot](../snapshot/20-Snapshot.md); it performs no disk/network I/O or long encoding. Runtime separately records [SnapshotMetadata](../snapshot/22-SnapshotMetadata.md) for the same boundary. Codec encodes the Snapshot asynchronously; Storage persists encoded chunks and metadata. During recovery, Codec decodes a verified artifact into a business Snapshot and StateAgent calls `restore(snapshot)` with no Raft position argument. Restore performs no blocking disk/network I/O. A snapshot failure is reported as an unchecked `SnapshotException` and keeps the Group unavailable. StateAgent closes each Snapshot after its final consumer, before calling `StateMachine.close()` once to release private state and resources. MVP0 activates fresh initialization and Apply; the same public interface retains inactive Query/Snapshot/Recovery methods for later phases.

# Snapshot / Sink / Recovery Runtime

`Sink`, `RealTimeSink`, and `AsyncSink` are owned by [Runtime Sink contracts](05-Sink.md), not Core.

## Current restart/replay capability

`io.hyperraft.runtime.recovery.ReplicaRecovery` owns the ordered startup validation and
replay algorithm for one Group. It receives `ElectionMetadataStorage`, `LogStorage`, and
the Group's `CommittedEntryApplier`; it never creates a StateMachine or starts a worker.
Its immutable `RecoveryResult` carries election metadata, validated log end/term and
committed boundary, and the position actually replayed. `RecoveryFailure` carries a typed
reason and failing index when applicable. `ReplicaAssembler` invokes recovery before
assembling a runnable agent, hands the applied position to `ApplyCoordinator`, and gives
the election metadata to `ReplicaStorage` for `ReplicaElection.restore` at start.

`ApplyGroup` owns the restored applied position. Only its pre-start handoff may set it;
normal runtime advancement remains confined to the Group's State stripe. Replay calls
the same typed command decoding and business apply adapter used by normal apply, but runs
serially on the startup thread before State stripes exist. Any failure prevents peer/client
admission. `ReplicaRuntime.start()` retains only execution and protocol startup duties.

## Future capabilities outside this phase

Snapshot and Sink APIs below remain future designs; this phase does not implement or wire
them into recovery.

```java
public final class SnapshotCoordinator {
    public CompletionStage<Snapshot> capture(GroupId groupId);
    public void restore(Snapshot snapshot);
    public void install(Snapshot snapshot);
}

public final class SinkRuntime {
    public void accept(GroupId groupId, LogEntry entry);
    public void start();
    public void stop();
}

interface DeliveryFlow {
    CompletionStage<Void> deliver(Sink sink, LogEntry entry);
}

interface RetryFlow {
    CompletionStage<Void> retry(Sink sink);
}

interface ReplayFlow {
    CompletionStage<Void> replay(Sink sink, long fromIndex);
}

```

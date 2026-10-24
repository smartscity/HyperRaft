# Snapshot / Sink / Recovery Runtime

`Sink`, `RealTimeSink`, and `AsyncSink` are owned by [Runtime Sink contracts](05-Sink.md), not Core.

## Current restart/replay capability

`io.hyperraft.runtime.recovery.ReplicaRecovery` owns the ordered startup validation and
replay algorithm for one Group. It receives `ElectionMetadataStorage`, `LogStorage`,
the Group's `CommittedEntryApplier`, and optional `SnapshotStorage` and
`SnapshotStateMachine`; it never creates a StateMachine or starts a worker.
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

## Current Snapshot lifecycle

`SnapshotService` is Node-local and admits one manual capture per hosted Replica, keyed by GroupId. `ApplyCoordinator` captures
the image and its actual applied index and log term on the Group's State stripe.
`SnapshotGroup` is that local Replica's capture owner; it saves the immutable image on a shared bounded Snapshot worker,
waits for durable publication, and only then compacts the log prefix. Save
failure completes the caller's future exceptionally without stopping a healthy
Replica.

`LeaderSnapshotFlow` owns per-follower `SnapshotTransferSession` instances. Each
session pins a validated reader, sends one bounded chunk at a time, correlates
ACKs, and retries on timeout or send failure. `FollowerSnapshotFlow` owns one
`SnapshotInstallSession`: it stages ordered chunks, validates and publishes the
Snapshot only after `MembershipLog.validateSnapshot` checks the known matching
checkpoint, freezes apply and local queries on the State stripe, reconciles the
log boundary, prepares the business image, and restores it on the stripe before
sending terminal success. Transfer failure leaves the old StateMachine intact;
failure after activation begins fails the Replica. A successful terminal ACK
advances the Leader's follower progress to the snapshot boundary, then ordinary
replication resumes.

On a higher term, `FollowerSnapshotFlow.tick` discards only an obsolete RECEIVING
session after preceding storage work completes. Cleanup runs through `ReplicaStorage`,
and its owner callback releases the session before ordinary replication resumes.
Cleanup rejection or I/O failure follows the fatal `ReplicaStorage` path so accepted
resources are not silently abandoned. Already published FREEZING/PREPARING/RESTORING
sessions finish activation, preserving
the freeze/restore lifecycle. No new term-owned state or independent cleanup worker exists.

`ReplicaStorageDirectory` isolates physical Snapshot/log state by NodeId and GroupId.
Same-Group replicas can capture at different indexes. Startup validates the Snapshot
and calls `MembershipLog.validateRetainedSnapshot` before reconciliation can erase
matching configuration evidence. It then reconciles the durable log before
`MembershipLog.recover` scans the configuration
baseline and retained suffix; only committed DATA entries reach business replay.
The recovered applied boundary cannot exceed the local committed boundary.

## Future Sink capability

Sink APIs below remain future designs; this phase does not implement them.

```java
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

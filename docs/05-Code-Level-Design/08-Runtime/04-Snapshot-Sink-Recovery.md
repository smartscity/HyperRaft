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

The Leader's `SnapshotTransferSession` takes ownership of the reader on the storage
worker immediately after `openLatest` returns, before the Replica callback can start
chunk reads. Shutdown detaches transfers and waits for actual pending I/O before
closing their readers. An early storage failure callback cannot release an in-use
reader or forget a reader opened after shutdown began. Higher-term cancellation at
the Replica owner occurs after pending I/O; old correlated ACKs cannot advance progress.

On a higher term, `FollowerSnapshotFlow.tick` discards only an obsolete RECEIVING
session after preceding storage work completes. Cleanup runs through `ReplicaStorage`,
and its owner callback releases the session before ordinary replication resumes.
Cleanup rejection or I/O failure follows the fatal `ReplicaStorage` path so accepted
resources are not silently abandoned. Already published FREEZING/PREPARING/RESTORING
sessions finish activation, preserving
the freeze/restore lifecycle. No new term-owned state or independent cleanup worker exists.

`SnapshotInstallSession` also owns a prepared business image from the instant
`readSnapshot` returns on the storage worker, including before the Replica completion
callback runs. Replacement, cancellation, failed staging and completed activation
release session resources through the existing storage operation. The Replica owner
releases the session only after that cleanup completes. This keeps filesystem cleanup
and application image disposal off the protocol hot path.

Shutdown detaches the session, waits for the actual pending storage task (not its
early failure callback) and any already-submitted freeze/restore work, then performs
idempotent session cleanup, releasing each owned receiver/image once. Shutdown need
not submit a new activation: a published
generation remains restart authority. It must neither close an image while restore
uses it nor lose an image produced after shutdown began. A late storage completion
cannot send an ACK or enqueue restore after session detachment.
Shutdown release may execute inline on the drain completion thread; it does not
require submitting new work to an executor that is already stopping. Routine
protocol cleanup uses the storage worker. A cleanup submission rejection fails
the Replica and its shutdown drain retains resource responsibility.

```mermaid
sequenceDiagram
    participant R as Replica owner
    participant F as FollowerSnapshotFlow
    participant S as SnapshotInstallSession
    participant IO as Accepted storage task
    participant AS as Submitted State work

    R->>F: stop(actual pending I/O completion)
    F->>F: detach session and suppress late callbacks
    Note over F,IO: Early storage failure callback is not I/O completion
    opt preparation already accepted
        IO->>S: prepared(readSnapshot image)
        Note over IO,S: Session owns image even after detach
    end
    IO-->>F: actual task finishes or fails
    opt freeze or restore already submitted
        AS-->>F: State operation finishes or fails
    end
    F->>S: close receiver and prepared image
    F-->>R: drain completes without ACK
    Note over R,S: Published Snapshot survives for restart reconciliation
```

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

# State / Storage Runtime

## Current ownership

`ApplyCoordinator` and `ApplyGroupRoster` assign each Group to one shared
`StateStripe`. Typed `StateWork` commands serialize committed apply, query,
Snapshot capture and restore. `ApplyGroup` owns applied progress and its
bounded `PendingApplyResults` ledger; `WriteApplication` owns the temporary
typed result lifecycle. Business `StateMachine.apply(Command<R>)` stays
synchronous and deterministic, with no transport callback.

A local result holds a reservation from before binding until after removal.
An observation of all permits free proves no binding at that instant. The
State stripe still executes every committed command. When any credit is
held, lookup uses the full immutable entry identity, even after step-down.

`ReplicaStorage` owns at most one in-flight durable operation per Replica.
It submits synchronous Storage operations to the shared Server executor and
returns continuations to the Replica dispatcher only after completion.
Storage owns file formats and force ordering; Runtime owns orchestration.
The coordinated publication lane uses a single command slot and a lazy
consumer on its existing managed writer. A different Group can bypass a
busy slot through the bounded server executor. The worker releases the slot
after I/O and before publishing either outcome. A monitor serializes admission
and close. The single consumer registers its thread, rechecks the volatile
slot and parks only while empty. An earlier offer is visible in the slot.
A later one leaves a permit. Interrupts and extra permits only trigger a
recheck. Close seals admission and wakes the writer. It reads the slot
after observing the seal and drains the last accepted command. No Group creates a storage thread or executor. See the
[durability flow](../../06-Core-Flows/06-Log-Replication-And-Durability-Flow.md)
and [typed result review](../../engineering/Typed-Write-Result-Review.md).

<details>
<summary>Earlier StateExecutor / StorageCoordinator proposal (not implemented APIs)</summary>

```java
public final class StateExecutor {
    public void apply(StateMachine<?> stateMachine, Command command);
    public <R> R query(StateMachine<?> stateMachine, Query<R> query);
}

public final class StorageCoordinator {
    public CompletionStage<Void> append(LogEntry entry);
    public CompletionStage<Void> append(List<LogEntry> entries);
    public CompletionStage<Void> sync();
    public void saveMetadata(GroupId groupId, RaftMetadata metadata);
}
```

`StorageCoordinator` hands physical operations to StorageAgent and completes the returned stages at the configured append/sync boundary. ReplicaAgent never performs blocking disk I/O or waits synchronously on these stages. `LogStorage.append` and `LogStorage.sync` remain the synchronous storage-side access contracts; StorageAgent invokes them on its own execution path. The [durability flow](../../06-Core-Flows/06-Log-Replication-And-Durability-Flow.md) defines when an ACK may be sent.

</details>

## Current State stripe mailbox

The MVP StateStripe consumes `StateWork` from a Tools
[batch mailbox](../01-Tools/04-Batch-Mailbox.md) on its existing managed worker.
Apply coalescing, query admission credits, and per-Group serial execution retain
Runtime ownership. The stripe stops publication before terminal draining and
never interrupts a business callback merely to close the mailbox.

The optional [State stripe wakeup](../../engineering/Apply-Wakeup-2026-12-13.md)
signals one binary permit after a successful mailbox publication and on
close. An idle worker waiting for that permit has a 10 ms fallback.
It always rechecks the lifecycle and drains the original FIFO. Notification
does not grant admission, publish a commit or select an execution order.

With [batched committed reads](../../engineering/Apply-Read-2026-12-14.md),
`ApplyGroup` selects a reader factory once and opens a fresh cursor for
each drain. The reader requests up to 32 entries within both the durable
commit and the remaining work budget. A miss in the
[storage cache](../05-Storage/01-Log.md#optional-committed-cache-cursor)
uses single reads through the requested end. Each entry still checks
admission, Group status, the committed boundary and the expected index.
Only a successful callback advances the data entry. Control entries
consume a slot without invoking business code. Failure leaves progress
at the last successful index. Unconsumed references leave scope on return.

Mailbox capacity reserves one coalesced Apply slot per maximum hosted Group,
the configured Query capacity, and two auxiliary slots per maximum hosted
Group. Snapshot and progress-sampling commands share the bounded auxiliary
quota; a consumed auxiliary command releases its credit before its callback.
All lanes publish to the same FIFO and execute on the same stripe. Auxiliary
saturation returns backpressure and cannot steal Apply or Query reservations.
These are queue bounds, not preemption of a blocking business callback.

Snapshot capture is a `StateWork` command that reads the Group's actual
`appliedIndex`, looks up its log term, and asks the optional
`SnapshotStateMachine` for an immutable image on the same stripe as apply.
Install uses separate freeze and restore commands. Freeze rejects local queries
and further apply only if the incoming Snapshot index is still ahead of the
applied state at that stripe ordering point. A stale image is acknowledged or
rejected without changing business state. Restore atomically establishes the
new business state and applied index before queued committed tail work resumes.

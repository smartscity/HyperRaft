# State / Storage Runtime

## Current ownership

`ApplyCoordinator` and `ApplyGroupRoster` assign each Group to one shared
`StateStripe`. Typed `StateWork` commands serialize committed apply, query,
Snapshot capture and restore. `ApplyGroup` owns applied progress and its
bounded `PendingApplyResults` ledger; `WriteApplication` owns the temporary
typed result lifecycle. Business `StateMachine.apply(Command<R>)` stays
synchronous and deterministic, with no transport callback.

`ReplicaStorage` delegates bounded ordered append/commit consumption to
`OrderedStorageQueue`. A shared storage worker persists commands without waiting
for owner collection between batches. The Replica owner collects completions in
order and retains all protocol continuations; exclusive storage work still waits
for the existing barrier. Accepted-memory replication does not redefine durable
log progress or the commit/Apply boundary.
Storage owns file formats and force ordering; Runtime owns orchestration.
No Group creates a storage thread or executor. See the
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

Mailbox capacity reserves one coalesced Apply slot and one State-retirement slot
per maximum hosted Group,
the configured Query capacity, and two auxiliary slots per maximum hosted
Group. Snapshot and progress-sampling commands share the bounded auxiliary
quota; a consumed auxiliary command releases its credit before its callback.
All lanes publish to the same FIFO and execute on the same stripe. Auxiliary
saturation returns backpressure and cannot steal Apply or Query reservations.
These are queue bounds, not preemption of a blocking business callback.

The stripe binds `StateWorkSignal` before its first drain. Every successful Apply,
query or auxiliary publication signals that worker after publishing. An empty
drain parks without a polling interval; LockSupport retains a permit when a signal
arrives just before the park. Work published before binding is consumed by the
first drain. Quiesce closes publication and signals the worker, which rejects
remaining accepted work before publishing terminal completion. The signal never
executes business callbacks on the publishing thread.

`unregisterAndDrain` withdraws a Group and crosses its FIFO State retirement
barrier. The caller awaits it outside State/protocol workers before closing the
log; accepted Replica storage I/O and Snapshot work have separate drainage owners.
If publication has stopped, retirement uses the stripe's terminal completion.
Neither this barrier nor unregistration reclaims the Group's lifetime mailbox
reservation. The public completion view cannot cancel the internal barrier.
The 2026-11-11 implementation is unverified; see the
[implementation record](../../engineering/Write-Pipeline-Implementation-2026-11-11.md).

Snapshot capture is a `StateWork` command that reads the Group's actual
`appliedIndex`, looks up its log term, and asks the optional
`SnapshotStateMachine` for an immutable image on the same stripe as apply.
Install uses separate freeze and restore commands. Freeze rejects local queries
and further apply only if the incoming Snapshot index is still ahead of the
applied state at that stripe ordering point. A stale image is acknowledged or
rejected without changing business state. Restore atomically establishes the
new business state and applied index before queued committed tail work resumes.


## Apply-driven local result publication

`PendingApplyResults` owns a bounded set of all reserved local results and their
exact-entry bindings. `WriteApplication` retains encoding state;
`ApplyResultNotification` remembers a publication across late-subscription races.
Remembering that some publication occurred does not suppress later publications:
each publication may signal the infrastructure subscriber again until closure.
The Server notice mailbox owns coalescing and its receipt owner owns unique
terminal delivery. This separation matters when an old role/term invalidation
reaches a reservation created after the new Replica view was published. If the
earlier notice is consumed before business Apply, the later actual Apply must
still signal; an earlier hint is not proof that the result was delivered.
After each ordered business Apply with a local result, `ApplyGroup` publishes
its applied and administrative progress and signals that entry before executing
the next entry. The signal only queues result work; it never invokes client code. Apply failure/stop and Replica role/term/running publication
invalidate reserved waiters, including unbound ones. Signals only enqueue into a
Server-owned bounded notice mailbox. No future or client continuation runs on the
State stripe or Replica owner. Closing a result never cancels committed Apply.

`ApplyProgressPublication` keeps one immutable raw publication containing its
original wall-clock instant, monotonic age origin, revision, applied index and
status. Each local completion still publishes before its notification. Reading
captures that one publication and projects the administrative DTO, including ISO
timestamp formatting and DTO validation, on the sampling caller. Repeated reads
do not advance its revision or refresh either clock. This removes string
formatting/parsing and administrative DTO construction from each serial Apply
publication without changing the observed progress or failure/stop states.

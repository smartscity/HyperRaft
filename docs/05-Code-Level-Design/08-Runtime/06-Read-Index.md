# ReadIndex batching

The Query + ReadIndex MVP uses one `ReadIndexCoordinator` per Group inside `ReplicaRuntime`. It runs only on the existing Replica dispatcher. `ReplicaRuntime.readIndex(deadlineNanos)` admits bounded requests asynchronously; it does not execute business Queries. The broader `ReadIndexService` interface shown in earlier architecture sketches is deferred.

Every new Leader appends at most one internal `NO_OP` for its term when it has not already committed a current-term entry. The leader waits for a current-term commit before starting a ReadIndex round. `NO_OP` follows normal replication and durability rules, advances the commit and applied indices, and never calls a business apply callback. The [log entry contract](../02-Core/05-Log.md) owns the kind field; the [storage contract](../05-Storage/01-Log.md) owns its durable encoding.

Requests admitted within `ReadSettings.maxBatchDelay` or until `maxBatchSize` share one Group-local batch. The coordinator keeps at most one active quorum round and bounded queued batches. A frozen batch sends empty `Replication` messages with unique peer request IDs on the existing peer transport. Only an ACK from a current-term voter with the exact request ID counts; duplicate, stale, and nonvoter responses do not count. Once the effective Group membership reaches quorum, the coordinator returns the current `commitIndex` to each live request in that batch. A later request joins another batch.

The owner checks existing batches before admitting at most one new read
per turn. Read admission leaves the rest of the turn available to heartbeats,
storage completion and ordinary work. While the batch remains valid, the
owner retries missing confirmations at most once per 100 ms per voter.
A lost response keeps its original ID and current-term prefix, including
after local compaction. An explicit rejection retires that probe. The next
attempt uses a fresh ID and the latest eligible prefix. No ordinary replication
ACK can substitute for a confirmation.

Term change, lost leadership, shutdown, deadline expiry, and cancellation invalidate or remove affected pending reads and release admission credit. Queue capacity failure returns backpressure. `LOCAL` reads bypass ReadIndex entirely. The Server then waits asynchronously for `appliedIndex >= readIndex` and dispatches the business Query on the same State stripe as apply; it rechecks leadership and term before returning success. The [Read Flow](../../06-Core-Flows/08-Read-Flow.md) describes the path, while the [Query RPC contract](../06-Transport/03-Message-Codec-Handler.md) owns the relative timeout field.

`ReadIndexCoordinator` and its package-private `ReadIndexBatch` live in
`io.hyperraft.runtime.replica.readindex`. The package owns batching/correlation;
Replica orchestration retains admission credits and dispatches events into it.

`ReadIndexBatches` owns open/queued/active batch lifecycle and the configured
pending-read bound. The coordinator retains term checks and heartbeat orchestration;
`ReadIndexBatch` retains deadline and distinct-voter correlation rules. Batch state
is detached before completion or invalidation callbacks release external credits.

### Compacted-prefix confirmation

A confirmation heartbeat uses the Leader's committed index and that index's term as its
`prevLogIndex`/`prevLogTerm`. It must not use the synthetic zero prefix: a healthy Follower
whose Snapshot has compacted that prefix correctly rejects it. This changes only the
construction of an existing empty Replication message. The same-term, exact-request-ID,
current-voter successful-ACK gate remains unchanged; Snapshot boundaries are never bypassed.

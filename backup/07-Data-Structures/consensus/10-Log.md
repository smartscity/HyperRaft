# Log

**Purpose and usage.** Replica-local logical Raft log index/term and bounded entry view, distinct from WAL files. **Package:** `core.log`; **module:** `hyperraft-core`. ReplicaAgent exclusively invokes it through ConsensusEngine; borrowed entry batches remain valid only while Runtime retains their payload leases. See [replication design](../../14-Code-Level-Design/06-Replication-Commit-Algorithm.md) and [write flow](../../flows/02-Write-Commit-Apply-Flow.md).

| Field | Type | Required | Description |
|---|---|---|---|
| `groupId` | `GroupId` | Yes | Group that owns this Log |
| `firstIndex` | `long` | Yes | First retained Log index |
| `lastIndex` | `long` | Yes | Last retained Log index |

## Purpose and usage

Group-local ordered replicated record sequence used for replication/replay/recovery. **Package:** `core.log`; **module:** `hyperraft-core`. ReplicaAgent is its sole mutable owner through ConsensusEngine. See the [write flow](../../flows/02-Write-Commit-Apply-Flow.md) and [domain index](00-README.md).

`entries(index, limit)` borrows at most `limit` contiguous entries starting **at and including** `index`; the returned LogEntryBatch is valid only for its owner-scoped lease. It does not allocate a List or load historical payload from disk synchronously. Runtime requests missing historical data from StorageAgent asynchronously. `truncate(index)` removes **index and all later uncommitted entries**; it refuses to remove committed entries or a protected snapshot boundary. `termAt(index)` and `matches(index,term)` read only already loaded, validated term metadata.

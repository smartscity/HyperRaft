# LogEntry

**Purpose and usage.** One indexed Raft entry with immutable logical metadata and an ownership-bound payload view. **Package:** `core.log`; **module:** `hyperraft-core`. ConsensusEngine/ReplicaAgent create and consume it; StorageAgent handles physical bytes through leased work records, and transient Bytes never outlive their lease. See [replication design](../../14-Code-Level-Design/06-Replication-Commit-Algorithm.md).

| Field | Type | Required | Description |
|---|---|---|---|
| `index` | `long` | Yes | Position within Group Log |
| `term` | `long` | Yes | Raft term in which entry was created |
| `kind` | `EntryKind` | Yes | Semantic entry type |
| `payload` | `Bytes` or validated configuration projection | Depends | COMMAND uses a borrowed read-only Bytes view; membership entries expose the validated logical configuration required by Core |

## Purpose and usage

Term/index-bound replicated input or membership-change record whose commit precedes apply. **Package:** `core.log`; **module:** `hyperraft-core`. Core retains term/index/kind and a bounded lifetime reference to payload; it cannot retain a view backed by a reusable ring slot after the lease expires. Runtime owns any asynchronous payload lease and arranges reload for older data. See [Bytes](../data/01-Bytes.md), the [write flow](../../flows/02-Write-Commit-Apply-Flow.md), and the [domain index](00-README.md).

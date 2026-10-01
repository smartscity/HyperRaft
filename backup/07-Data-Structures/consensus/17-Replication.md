# Replication

**Purpose and usage.** Logical leader-to-peer replication body, including empty-entry heartbeat. **Package:** `core.replication`; **module:** `hyperraft-core`. Leader ReplicaAgent supplies it to `Request<Replication>`; receiver validates term, identity and prefix before any durable acknowledgement. Codec owns wire layout; a borrowed batch is valid only while its owner lease is retained. See [message envelope](../message/02-Request.md) and [write flow](../../flows/02-Write-Commit-Apply-Flow.md).

| Field | Type | Required | Description |
|---|---|---|---|
| `term` | `long` | Yes | Leader term |
| `leaderId` | `NodeId` | Yes | Current Leader identity |
| `prevLogIndex` | `long` | Yes | Index immediately before entries |
| `prevLogTerm` | `long` | Yes | Term at prevLogIndex |
| `entries` | borrowed/batched `LogEntry` view | Yes | Zero or more entries; empty for heartbeat |
| `leaderCommit` | `long` | Yes | Leader current committed index |

`term` and `leaderId` remain protocol authority inputs even though Header also routes the message. Header identity must match the authenticated peer connection; it cannot substitute for the Raft term. `entries` starts at `prevLogIndex + 1` and can be empty. The receiver's commit ceiling is bounded by the current leader's verified matching prefix and local durability.

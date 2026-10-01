# ReplicationResult

**Purpose and usage.** Logical Follower result body for `Response<ReplicationResult>`. **Package:** `core.replication`; **module:** `hyperraft-core`. ReplicaAgent creates it only after the required HardState/WAL durability gate; the Leader validates request correlation, peer, term and log generation before updating progress. See [response envelope](../message/03-Response.md) and [write flow](../../flows/02-Write-Commit-Apply-Flow.md).

| Field | Type | Required | Description |
|---|---|---|---|
| `term` | `long` | Yes | Responder term |
| `success` | `boolean` | Yes | Whether prefix match/append succeeded |
| `matchIndex` | `long` | Yes on success | Highest index durably acknowledged by Follower |
| `conflictIndex` | `long` | No | Backtracking hint |
| `conflictTerm` | `long` | No | Backtracking hint |

`matchIndex` is meaningful only on success and cannot exceed the matched index sent in the correlated request. Conflict hints are meaningful only on failure. A stale reply cannot advance or regress progress after a generation change. `success` means durable append acknowledgement, not quorum commit or application Apply.

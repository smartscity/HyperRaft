# StateProgressRecord

**Purpose and usage.** StateAgent-to-ReplicaAgent progress and request completion after ordered Apply/finalization. **Package:** `runtime.handoff`; **module:** `hyperraft-runtime`. StateAgent produces it using an admission-reserved return slot; ReplicaAgent consumes and releases the token exactly once. See [write flow](../../flows/02-Write-Commit-Apply-Flow.md) and [StateAgent LLD](../../14-Code-Level-Design/11-State-Apply-Query.md).

| Field | Type | Meaning |
|---|---|---|
| `groupId` | `GroupId` | Owner Group |
| `appliedIndex` | `long` | Highest contiguous finalized Apply index |
| `requestLogIndex` | `long?` | Specific local request completed or failed, if any |
| `originalPosition` | `LogPosition?` | Original completed position, including for a duplicate idempotent command |
| `failureCode` / `requestStatus` | bounded code / `RequestStatus?` | Platform failure only; no business apply Response |
| `generation` | `long` | Reject stale owner completions |
| `returnToken` | `CompletionToken` | Pre-reserved one-time completion |

Progress may coalesce, but a request-specific original position or failure cannot disappear. `originalPosition` does not itself establish commit; this record is emitted only after the owning StateAgent has passed the Commit + Apply/finalization gate. No live State, borrowed Bytes or application Result crosses this write completion.

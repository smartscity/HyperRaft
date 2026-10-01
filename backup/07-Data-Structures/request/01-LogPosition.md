# LogPosition

**Purpose and usage.** Successful write position observed by the caller after the API's Commit + Apply/finalization completion gate. **Package:** `api.request`; **module:** `hyperraft-api`. ReplicaAgent determines the replicated position, StateAgent confirms ordered Apply, and the SDK returns the immutable value. See [write flow](../../flows/02-Write-Commit-Apply-Flow.md) and [public API](../../14-Code-Level-Design/03-Public-API.md).

| Field | Type | Required | Description |
|---|---|---|---|
| `groupId` | `GroupId` | Yes | Authoritative Group identity |
| `logIndex` | `long` | Yes | Original execution Log index |
| `term` | `long` | Yes | Term of that entry |

For an already completed identical idempotent command, return its **original** execution position. The position contains no business Result. A manually constructed or decoded position alone is not a commit certificate; only the normal successful completion path gives the Commit + Apply guarantee. Timeout after admission may be UNKNOWN despite eventual execution.

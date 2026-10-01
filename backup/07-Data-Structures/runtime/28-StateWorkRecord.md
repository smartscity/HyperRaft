# StateWorkRecord

**Purpose and usage.** Bounded, contiguous committed-range notification from ReplicaAgent to StateAgent. **Package:** `runtime.handoff`; **module:** `hyperraft-runtime`. Producer reserves downstream work/return credits before accepting irreversible work; StateAgent copies fixed metadata into owner-local state, retains any payload lease needed beyond the slot, then releases the ring slot. See [write flow](../../flows/02-Write-Commit-Apply-Flow.md) and [queue ownership](../../14-Code-Level-Design/10-Queue-Buffer-Ownership.md).

| Field | Type | Meaning |
|---|---|---|
| `groupId` | `GroupId` | Owner Group |
| `fromExclusive` | `long` | Last already dispatched/finished index, excluded |
| `toInclusive` | `long` | Highest contiguous committed index to process, included |
| `entries` | borrowed/owned `LogEntryBatch` handle | Valid only under retained lease; no per-entry List allocation |
| `generation` | `long` | Group owner incarnation/fence |
| `returnToken` | `CompletionToken` | Pre-reserved return capacity |

A range may coalesce with another contiguous range, but no request-specific completion or failure may be lost. StateAgent applies each COMMAND once in Log order; NO_OP only advances progress. Physical word layout is selected with the implementation and must preserve the above facts; no layout is claimed already frozen.

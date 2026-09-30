# StateWorkRecord

| Property | Value |
|---|---|
| Producer | `ReplicaAgent` |
| Consumer | `StateAgent` |
| Minimum fields | GroupId, committedFrom, committedTo, generation |

Exact physical word layout is frozen before implementation.

## Purpose and usage

Committed-range handoff to StateAgent. **Domain:** `runtime`. **Module:** `hyperraft-runtime`. **Where used:** [`02-Write-Commit-Apply-Flow.md`](../../flows/02-Write-Commit-Apply-Flow.md). See the [domain index](00-README.md) for neighboring structures.

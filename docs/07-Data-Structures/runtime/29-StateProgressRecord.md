# StateProgressRecord

| Property | Value |
|---|---|
| Producer | `StateAgent` |
| Consumer | `ReplicaAgent` |
| Minimum fields | GroupId, appliedIndex, result |

Exact physical word layout is frozen before implementation.

## Purpose and usage

Applied-index/result completion and read-wakeup progress returned to ReplicaAgent. **Domain:** `runtime`. **Module:** `hyperraft-runtime`. **Where used:** [`02-Write-Commit-Apply-Flow.md`](../../flows/02-Write-Commit-Apply-Flow.md). See the [domain index](00-README.md) for neighboring structures.

# DurabilityWorkRecord

| Property | Value |
|---|---|
| Producer | `ReplicaAgent` |
| Consumer | `StorageAgent` |
| Minimum fields | GroupId, index/range, buffer handle, generation |

Exact physical word layout is frozen before implementation.

## Purpose and usage

ReplicaAgent-to-StorageAgent append/force work handoff. **Domain:** `runtime`. **Module:** `hyperraft-runtime`. **Where used:** [`02-Write-Commit-Apply-Flow.md`](../../flows/02-Write-Commit-Apply-Flow.md). See the [domain index](00-README.md) for neighboring structures.

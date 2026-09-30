# DurabilityCompletionRecord

| Property | Value |
|---|---|
| Producer | `StorageAgent` |
| Consumer | `ReplicaAgent` |
| Minimum fields | GroupId, durableIndex, result, generation |

Exact physical word layout is frozen before implementation.

## Purpose and usage

StorageAgent-to-ReplicaAgent completion, never silently droppable. **Domain:** `runtime`. **Module:** `hyperraft-runtime`. **Where used:** [`02-Write-Commit-Apply-Flow.md`](../../flows/02-Write-Commit-Apply-Flow.md). See the [domain index](00-README.md) for neighboring structures.

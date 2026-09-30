# Log

| Field | Type | Required | Description |
|---|---|---|---|
| `groupId` | `GroupId` | Yes | Group that owns this Log |
| `firstIndex` | `long` | Yes | First retained Log index |
| `lastIndex` | `long` | Yes | Last retained Log index |

## Purpose and usage

Group-local ordered replicated record sequence used for replication/replay/recovery. **Domain:** `consensus`. **Module:** `hyperraft-core`. **Where used:** [`02-Write-Commit-Apply-Flow.md`](../../flows/02-Write-Commit-Apply-Flow.md). See the [domain index](00-README.md) for neighboring structures.

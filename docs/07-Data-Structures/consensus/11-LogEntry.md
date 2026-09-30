# LogEntry

| Field | Type | Required | Description |
|---|---|---|---|
| `index` | `long` | Yes | Position within Group Log |
| `term` | `long` | Yes | Raft term in which entry was created |
| `kind` | `EntryKind` | Yes | Semantic entry type |
| `payload` | TBD | Depends | Data associated with entry kind |

## Purpose and usage

Term/index-bound replicated input or membership-change record whose commit precedes apply. **Domain:** `consensus`. **Module:** `hyperraft-core`. **Where used:** [`02-Write-Commit-Apply-Flow.md`](../../flows/02-Write-Commit-Apply-Flow.md). See the [domain index](00-README.md) for neighboring structures.

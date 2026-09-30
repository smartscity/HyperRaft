# AppendEntriesResponse

| Field | Type | Required | Description |
|---|---|---|---|
| `term` | `long` | Yes | Responder term |
| `success` | `boolean` | Yes | Whether prefix match/append succeeded |
| `matchIndex` | `long` | Yes on success | Highest index durably acknowledged by Follower |
| `conflictIndex` | `long` | No | Backtracking hint |
| `conflictTerm` | `long` | No | Backtracking hint |

## Purpose and usage

Follower consistency/durability acknowledgement and conflict feedback used by leader replication. **Domain:** `consensus`. **Module:** `hyperraft-core; hyperraft-codec for wire`. **Where used:** [`02-Write-Commit-Apply-Flow.md`](../../flows/02-Write-Commit-Apply-Flow.md). See the [domain index](00-README.md) for neighboring structures.

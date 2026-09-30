# AppendEntriesRequest

Logical protocol fields; physical wire layout belongs to Codec.

| Field | Type | Required | Description |
|---|---|---|---|
| `term` | `long` | Yes | Leader term |
| `leaderId` | `NodeId` | Yes | Current Leader identity |
| `prevLogIndex` | `long` | Yes | Index immediately before entries |
| `prevLogTerm` | `long` | Yes | Term at prevLogIndex |
| `entries` | borrowed/batched `LogEntry` view | Yes | Zero or more entries; empty for heartbeat |
| `leaderCommit` | `long` | Yes | Leader current committed index |

## Purpose and usage

Leader-to-peer log replication/heartbeat request; GroupId belongs to the message envelope. **Domain:** `consensus`. **Module:** `hyperraft-core; hyperraft-codec for wire`. **Where used:** [`02-Write-Commit-Apply-Flow.md`](../../flows/02-Write-Commit-Apply-Flow.md). See the [domain index](00-README.md) for neighboring structures.

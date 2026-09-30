# PeerReplicationProgress

Leader-local progress for one remote Replica.

| Field | Type | Required | Description |
|---|---|---|---|
| `nodeId` | `NodeId` | Yes | Remote Replica Node |
| `nextIndex` | `long` | Yes | Next Log index to send |
| `matchIndex` | `long` | Yes | Highest index durably acknowledged by peer |
| `lastAckNanos` | `long` | Yes | Monotonic runtime timestamp for failure detection |

## Purpose and usage

Leader-only next/match-index tracking for each remote Replica; recreated upon leader change. **Domain:** `consensus`. **Module:** `hyperraft-core`. **Where used:** [`02-Write-Commit-Apply-Flow.md`](../../flows/02-Write-Commit-Apply-Flow.md). See the [domain index](00-README.md) for neighboring structures.

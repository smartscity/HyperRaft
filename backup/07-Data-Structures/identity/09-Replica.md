# Replica

| Field | Type | Required | Description |
|---|---|---|---|
| `groupId` | `GroupId` | Yes | Owning Group |
| `nodeId` | `NodeId` | Yes | Local Node |
| `role` | `Role` | Yes | Current Replica role |
| `currentTerm` | `long` | Yes | Latest Raft term known locally |
| `votedFor` | `NodeId?` | No | Node voted for in current term |
| `log` | `Log` | Yes | Local Group Log |
| `commitIndex` | `long` | Yes | Highest committed Log index known locally |
| `appliedIndex` | `long` | Yes | Highest committed Log index applied locally |

## Purpose and usage

Per-Node participant of one Group, owning protocol role/progress under ReplicaAgent. **Domain:** `identity`. **Module:** `hyperraft-core`. **Where used:** [`05-Election-Flow.md`](../../flows/05-Election-Flow.md). See the [domain index](00-README.md) for neighboring structures.

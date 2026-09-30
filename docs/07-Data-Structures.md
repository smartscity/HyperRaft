# HyperRaft Data Structures

This document is the field-level Source of Truth for frozen classes, records, and value objects.

> `06-Class-Design.md` defines which classes exist and why.  
> This document defines what data each approved type contains.


## Node

| Field | Type | Required | Description |
|---|---|---|---|
| `nodeId` | `NodeId` | Yes | Stable Node identity |
| `endpoint` | `Endpoint` | Yes | Current network location |

## Endpoint

| Field | Type | Required | Description |
|---|---|---|---|
| `host` | `String` | Yes | DNS name or IP address |
| `port` | `int` | Yes | HyperRaft communication port |

## Replica

| Field | Type | Required | Description |
|---|---|---|---|
| `groupId` | `GroupId` | Yes | Owning Group |
| `nodeId` | `NodeId` | Yes | Local Node |
| `role` | `Role` | Yes | Current Replica role |
| `currentTerm` | `long` | Yes | Current Raft term |
| `votedFor` | `NodeId?` | No | Vote in current term |
| `log` | `Log` | Yes | Local Group Log |
| `commitIndex` | `long` | Yes | Highest committed index |
| `appliedIndex` | `long` | Yes | Highest applied index |

**Invariant:** `appliedIndex <= commitIndex`

## LogEntry

| Field | Type | Required | Description |
|---|---|---|---|
| `index` | `long` | Yes | Group-local Log position |
| `term` | `long` | Yes | Creation term |
| `kind` | `EntryKind` | Yes | Entry semantic type |
| `payload` | TBD | Depends | Entry data |

## Snapshot

| Field | Type | Required | Description |
|---|---|---|---|
| `index` | `long` | Yes | Last included Log index |
| `term` | `long` | Yes | Term at Snapshot index |
| `configuration` | `Configuration` | Yes | Configuration at capture point |
| `applicationState` | `S / Handle` | Yes | Recoverable application state |


## Enum Definitions
### Role

| Value | Description |
|---|---|
| `LEADER` | Leader Replica of the Group |
| `FOLLOWER` | Voting follower Replica |
| `CANDIDATE` | Replica participating in election |
| `LEARNER` | Non-voting Replica |

### EntryKind

`EntryKind` is finalized by `09-Raft-Protocol.md`.

The data structure is intentionally not expanded until the required LogEntry semantic types are frozen.

## Invariants

| Invariant | Description |
|---|---|
| `appliedIndex <= commitIndex` | State cannot be applied beyond committed Log |
| `(GroupId, index)` identifies a logical LogEntry | Log index is scoped to one Group |
| `Snapshot.index` and `Snapshot.term` refer to the same Log position | Snapshot recovery position must be internally consistent |
| `Snapshot.configuration` belongs to the Snapshot position | Membership recovery must match captured state |
| `NodeId` is independent of `Endpoint` | Network location may change without changing Node identity |

## Physical Records

Physical storage records, queue records, Segment layouts, checksums, alignment, wire headers, and buffer layouts are added here only after their owning design is frozen.

| Item | Required Definition |
|---|---|
| Owner | Class / Agent / subsystem that owns the record |
| Producer | Who creates or publishes it |
| Consumer | Who reads or consumes it |
| Fields | Exact field names and types |
| Lifetime | Creation to release/reuse boundary |
| Ownership transfer | When referenced buffers/handles change owner |
| Capacity / size | Fixed or bounded size rules |
| Version | Persistence/wire compatibility version where applicable |

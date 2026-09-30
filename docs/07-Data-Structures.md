# HyperRaft Data Structures

This document is the field-level Source of Truth for frozen classes, records, and value objects.

> `06-Class-Design.md` defines which classes exist and why.  
> This document defines what data each approved type contains.

## Identity Value Objects

| Type | Underlying Type | Description |
|---|---|---|
| `ClusterId` | TBD | Stable Cluster identity |
| `NodeId` | TBD | Stable Node identity |
| `GroupId` | TBD | Stable Group identity |

## Cluster

| Field | Type | Required | Description |
|---|---|---|---|
| `clusterId` | `ClusterId` | Yes | Stable HyperRaft Cluster identity |
| `nodes` | `Node[]` / logical collection | Yes | Nodes known to the Cluster |
| `groups` | `Group[]` / logical collection | Yes | Logical Raft Groups in the Cluster |

## Endpoint

| Field | Type | Required | Description |
|---|---|---|---|
| `host` | `String` | Yes | DNS name or IP address |
| `port` | `int` | Yes | HyperRaft communication port |

## Node

| Field | Type | Required | Description |
|---|---|---|---|
| `nodeId` | `NodeId` | Yes | Stable Node identity |
| `endpoint` | `Endpoint` | Yes | Current Node network location |

## Group

| Field | Type | Required | Description |
|---|---|---|---|
| `groupId` | `GroupId` | Yes | Stable Group identity |
| `membership` | `Membership` | Yes | Group membership state |
| `configuration` | `Configuration` | Yes | Current committed membership configuration |

## Replica

| Field | Type | Required | Description |
|---|---|---|---|
| `groupId` | `GroupId` | Yes | Owning Group |
| `nodeId` | `NodeId` | Yes | Local Node |
| `role` | `Role` | Yes | Current Replica role |
| `currentTerm` | `long` | Yes | Latest Raft term known locally |
| `votedFor` | `NodeId?` | No | Node voted for in current term |
| `log` | `Log` | Yes | Local Group Log |
| `commitIndex` | `long` | Yes | Highest committed Log index |
| `appliedIndex` | `long` | Yes | Highest Log index applied to ManagedState |

## Log

| Field | Type | Required | Description |
|---|---|---|---|
| `groupId` | `GroupId` | Yes | Group that owns this Log |
| `firstIndex` | `long` | Yes | First retained Log index |
| `lastIndex` | `long` | Yes | Last retained Log index |

## LogEntry

| Field | Type | Required | Description |
|---|---|---|---|
| `index` | `long` | Yes | Position within the Group Log |
| `term` | `long` | Yes | Raft term in which the entry was created |
| `kind` | `EntryKind` | Yes | Semantic type of the entry |
| `payload` | TBD | Depends | Data associated with the entry kind |

## Command

| Field | Type | Required | Description |
|---|---|---|---|
| `payload` | TBD | Yes | Opaque application command data |
| `idempotencyIdentity` | TBD | No | Optional idempotency identity |

## Query

| Field | Type | Required | Description |
|---|---|---|---|
| `payload` | TBD | Yes | Opaque application query data |
| `consistency` | TBD | Yes | Requested read consistency |

## Membership

| Field | Type | Required | Description |
|---|---|---|---|
| `configuration` | `Configuration` | Yes | Current committed Configuration |
| `jointConfiguration` | `Configuration?` | No | Transitional Configuration during Joint Consensus |

## Configuration

| Field | Type | Required | Description |
|---|---|---|---|
| `voters` | `NodeId[]` / logical collection | Yes | Voting members |
| `learners` | `NodeId[]` / logical collection | Yes | Non-voting learner members |

## ManagedState<S>

| Field | Type | Required | Description |
|---|---|---|---|
| `state` | `S` | Yes | Active application State |

## Snapshot

| Field | Type | Required | Description |
|---|---|---|---|
| `index` | `long` | Yes | Last Log index represented by the Snapshot |
| `term` | `long` | Yes | Term of the LogEntry at Snapshot index |
| `configuration` | `Configuration` | Yes | Group Configuration at the Snapshot position |
| `applicationState` | `S / Handle` | Yes | Recoverable application state |

## Sink Configuration

| Field | Type | Required | Description |
|---|---|---|---|
| `sinkId` | TBD | Yes | Stable Sink identity |
| `type` | `SinkType` | Yes | Sink adapter type |
| `enabled` | `boolean` | Yes | Whether publishing is enabled |
| `target` | TBD | Yes | Logical target such as Kafka topic |
| `partitionKey` | TBD | No | Application-defined partitioning strategy |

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

The enum is added here after the protocol review freezes the required LogEntry semantic types.

### SinkType

`SinkType` identifies the configured Sink adapter.

The initial design reserves Kafka and custom application Sink implementations without introducing Kafka dependencies into Raft Core.

## Physical Records

Physical storage records, queue records, Segment layouts, checksums, alignment, wire headers, and buffer layouts are added only after their owning design is frozen.

### Physical Record Specification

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

## Runtime Queue Records

Runtime queue records are added after `thread-model/00-README.md` freezes each cross-Agent channel.

Each queue record must define its own field table in this document after the record is approved.

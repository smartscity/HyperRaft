# Raft Log and Replication Data Structures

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
| `voters` | logical `NodeId` collection | Yes | Voting members |
| `learners` | logical `NodeId` collection | Yes | Non-voting learner members |

## PeerReplicationProgress

Leader-local progress for one remote Replica.

| Field | Type | Required | Description |
|---|---|---|---|
| `nodeId` | `NodeId` | Yes | Remote Replica Node |
| `nextIndex` | `long` | Yes | Next Log index to send to the peer |
| `matchIndex` | `long` | Yes | Highest index durably acknowledged by the peer under the configured durability contract |
| `lastAckNanos` | `long` | Yes | Runtime monotonic timestamp used only for failure detection |

## AppendEntries Request

Logical protocol fields; physical wire layout belongs to Codec.

| Field | Type | Required | Description |
|---|---|---|---|
| `term` | `long` | Yes | Leader term |
| `leaderId` | `NodeId` | Yes | Current Leader identity |
| `prevLogIndex` | `long` | Yes | Index immediately before transmitted entries |
| `prevLogTerm` | `long` | Yes | Term at `prevLogIndex` |
| `entries` | borrowed/batched LogEntry view | Yes | Zero or more Log entries; empty for heartbeat |
| `leaderCommit` | `long` | Yes | Leader's current committed index |

## AppendEntries Response

| Field | Type | Required | Description |
|---|---|---|---|
| `term` | `long` | Yes | Responder term |
| `success` | `boolean` | Yes | Whether prefix match/append succeeded |
| `matchIndex` | `long` | Yes on success | Highest index durably acknowledged by the Follower |
| `conflictIndex` | `long` | No | Backtracking hint |
| `conflictTerm` | `long` | No | Backtracking hint |

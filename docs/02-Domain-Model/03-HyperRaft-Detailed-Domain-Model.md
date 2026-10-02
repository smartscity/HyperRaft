# 02. HyperRaft Detailed Domain Model

## 1. Purpose

This document defines the **detailed domain model** of HyperRaft.

It extends the core domain model without changing the approved top-level architecture.

The purpose of this layer is to clarify protocol-level domain concepts that are important enough to model explicitly, especially:

- Group
- Node
- Replica
- Membership
- Member
- StateMachine
- Log
- Snapshot
- Sink

Implementation details such as threads, agents, queues, transport internals, codecs, ReadIndex batching, and storage layout are intentionally excluded.

---

## 2. Detailed Domain Relationships

```mermaid
classDiagram
    direction TB

    class Cluster
    class Group
    class Node
    class Replica

    class ReplicaRole {
        <<enumeration>>
        LEADER
        FOLLOWER
        LEARNER
    }

    class Membership {
        +state: MembershipState
        +configurationLogIndex: long
        +currentMembers: Set~Member~
        +nextMembers: Set~Member~
    }

    class MembershipState {
        <<enumeration>>
        STABLE
        JOINT
    }

    class Member {
        +nodeId: NodeId
        +role: MembershipRole
    }

    class MembershipRole {
        <<enumeration>>
        VOTER
        LEARNER
    }

    class Log
    class LogEntry
    class StateMachine
    class ApplicationState
    class Snapshot

    class Sink
    class RealTimeSink
    class AsyncSink

    Cluster "1" o-- "0..*" Group : assigns
    Cluster "1" o-- "1..*" Node : hosts

    Group "1" o-- "1..*" Replica : replicated by
    Node "1" o-- "0..*" Replica : hosts
    Replica --> ReplicaRole : runtime role

    Group "1" *-- "1" Membership : membership

    Membership "1" *-- "1..*" Member : currentMembers
    Membership "1" *-- "0..*" Member : nextMembers
    Membership --> MembershipState : state

    Member --> MembershipRole : role
    Member ..> Node : references by NodeId

    Replica "1" --> "1" Log : local logical log
    Replica "1" --> "1" StateMachine : local execution boundary
    Log "1" *-- "0..*" LogEntry : contains
    StateMachine "1" *-- "1" ApplicationState : owns

    Group "1" o-- "0..*" Snapshot : recovery checkpoints

    Group "1" o-- "0..*" Sink : configures
    Sink <|-- RealTimeSink
    Sink <|-- AsyncSink
```

---

## 3. Core Topology

The core topology remains unchanged:

```text
Cluster
├── Group
└── Node

Group
└── Replica

Node
└── Replica
```

A `Replica` represents one `Group` running on one `Node`.

Conceptually:

```text
Replica = Group × Node
```

A Group is assigned to exactly one Cluster at a time, and all Replicas of that Group must be hosted by Nodes inside that Cluster.

```text
Cluster
├── Node-1
│   ├── Replica(Group-1001) -> LEADER
│   ├── Replica(Group-1002) -> FOLLOWER
│   └── Replica(Group-1007) -> FOLLOWER
├── Node-2
│   ├── Replica(Group-1001) -> FOLLOWER
│   ├── Replica(Group-1003) -> LEADER
│   └── Replica(Group-1007) -> FOLLOWER
└── Node-3
    ├── Replica(Group-1001) -> FOLLOWER
    ├── Replica(Group-1002) -> LEADER
    └── Replica(Group-1003) -> FOLLOWER
```

`Replica` is a runtime entity.

It owns the local execution and recovery state required for that Group on that Node.

---

## 4. Membership Domain

### 4.1 Membership

`Membership` describes the effective Raft membership configuration of one Group. Its `Member` NodeIds determine actual Replica participation. Control Plane Placement computes desired Cluster and Replica Nodes outside Core; a difference becomes a `MembershipChange` request and takes effect only through the applicable consensus transition.

```text
Membership
├── state
├── configurationLogIndex
├── currentMembers
└── nextMembers
```

The model is intentionally direct and avoids unnecessary wrapper types.

---

### 4.2 MembershipState

`MembershipState` describes the configuration phase of the entire Group membership.

```java
public enum MembershipState {
    STABLE,
    JOINT
}
```

Meaning:

- `STABLE`: the Group has one effective membership configuration.
- `JOINT`: the Group is transitioning between two configurations using Raft Joint Consensus.

`MembershipState` belongs to `Membership`, not to `Member`.

---

### 4.3 Member

`Member` represents one node entry inside a Group membership configuration.

```java
public record Member(
        NodeId nodeId,
        MembershipRole role
) {
}
```

A Member does not have a separate `memberId`.

Its identity within a Group membership is determined by its `nodeId`.

A Member is a **configuration concept**, not a runtime Replica.

---

### 4.4 MembershipRole

`MembershipRole` describes how one Member participates in Raft consensus.

```java
public enum MembershipRole {
    VOTER,
    LEARNER
}
```

Meaning:

- `VOTER`: participates in quorum and elections.
- `LEARNER`: receives replicated state but does not participate in voting quorum.

`MembershipRole` is a Group Membership qualification. `ReplicaRole` is the current Group-local runtime role: VOTER maps to FOLLOWER or LEADER, while LEARNER maps to LEARNER. Formal candidacy is an election phase of a VOTER Replica, not another persistent runtime role.

The first version intentionally does not include generic fields such as:

```text
priority
weight
attributes
```

Any future member-level property must have explicit protocol semantics before being added.

---

## 5. Replica vs Member

`Replica` and `Member` describe different dimensions.

### Replica

Replica describes **runtime placement**:

```text
Group 100
+
Node 3
=
Replica(Group100, Node3)
```

A Replica identifies the local Group placement. Its runtime realization associates runtime state such as:

```text
Log
StateMachine
commit progress
apply progress
runtime role
```

Runtime role is Group-local:

```text
Node-1
├── Group-1001 Replica -> LEADER
├── Group-1002 Replica -> FOLLOWER
└── Group-1003 Replica -> LEARNER
```

A Node therefore has no global Leader/Follower role.

Client Registry topology does not attach a role to `Node`. The Client's internal Router may cache observed roles **per Group** to choose a request target, but this is a routing hint; the Server's effective Membership and local Replica role remain authoritative.

### Member

Member describes **consensus configuration**:

```text
Group 100 membership:

Node1 -> VOTER
Node2 -> VOTER
Node3 -> LEARNER
```

A node can remain present in Membership even when its Replica is temporarily unavailable.

Therefore:

```text
Replica != Member
```

Canonical interpretation:

> Replica describes where a Group is running.  
> Member describes who participates in the Group's consensus configuration.

`Member` references `Node` by `NodeId`.

It does not own a Replica, and Replica is not a subtype of Member.


### Cluster Boundary

A Group belongs to exactly one Cluster at a time.

Its Membership may reference only Nodes that belong to that Cluster.

Therefore:

```text
Group-1001 -> PROD-HK-03
```

means every Replica and every election participant for Group-1001 is inside `PROD-HK-03`.

Leader election cannot select a Node from another Cluster.

A Cluster may contain many Groups, and each Group elects its own Leader independently. There is no Cluster-global Leader.

---

## 6. Stable Membership

A stable configuration contains only `currentMembers`.

Example:

```text
state = STABLE

currentMembers:
    A VOTER
    B VOTER
    C VOTER

nextMembers:
    empty
```

In this state, all quorum calculations use `currentMembers`.

---

## 7. Joint Membership

During membership transition, the Group enters `JOINT`.

Example: adding Node D as a Voter.

```text
state = JOINT

currentMembers:
    A VOTER
    B VOTER
    C VOTER

nextMembers:
    A VOTER
    B VOTER
    C VOTER
    D VOTER
```

During Joint Consensus:

```text
quorum(currentMembers)
AND
quorum(nextMembers)
```

must both be satisfied.

After the transition completes:

```text
state = STABLE

currentMembers = previous nextMembers
nextMembers = empty
```

---

## 8. Role Transition

The model also supports role changes without introducing additional membership wrapper types.

Example: promoting Node D from Learner to Voter.

```text
currentMembers:
    D LEARNER

nextMembers:
    D VOTER
```

Example: removing Node C.

```text
currentMembers:
    C VOTER

nextMembers:
    C absent
```

This avoids fields such as:

```text
currentRole
nextRole
membershipState on Member
```

The old and new configurations are represented directly by the two member sets.

---

## 9. Membership Structure

Recommended structure:

```java
public record Membership(
        MembershipState state,
        long configurationLogIndex,
        Set<Member> currentMembers,
        Set<Member> nextMembers
) {
}
```

Recommended invariants:

- `currentMembers` must not be empty for an active Group.
- `nodeId` must be unique within `currentMembers`.
- `nodeId` must be unique within `nextMembers`.
- `nextMembers` must be empty when `state == STABLE`.
- `nextMembers` must be non-empty when `state == JOINT`.
- `MembershipRole` must be explicit for every Member.
- `configurationLogIndex` identifies the Raft log position associated with the effective membership state.

The exact Java validation strategy is left to the code-level design layer.

---

## 10. Replica Domain

Each Replica is associated at runtime with:

```text
Replica
├── Log
└── StateMachine
      └── ApplicationState
```

### Log

Represents the logical Raft log associated with one Replica.

`LogEntry` is part of the Core domain model. Its physical encoding, `LogStorage`, segment format, page-cache behavior, fsync policy, and storage layout belong to storage design.


### LogEntry

Represents one ordered Raft log record inside a `Log`.

`LogEntry` is a Core domain object; storage-specific representation must not leak into it.

### StateMachine

Represents the application-provided deterministic business execution boundary.

The StateMachine:

- applies committed Commands
- updates application state
- serves application queries

The StateMachine does not manually publish events.

### ApplicationState

Represents private application state owned by the StateMachine.

Examples:

```text
Account State
Order State
Position State
Matching State
```

`ApplicationState` is a domain concept and does not require a public Java interface.

---

## 11. Snapshot Domain

A Group owns its recovery history through Snapshots.

```text
Group
└── Snapshot*
```

A Snapshot represents a recoverable checkpoint at a defined applied position.

Replica runtime coordinates snapshot capture and restore, but Snapshot is not permanently owned by the Replica process that created it.

Snapshot storage may use:

```text
Local File
S3-compatible Object Storage
```

These are storage backends, not separate core domain entities.

---

## 12. Sink Domain

A Group may configure zero or more Sinks.

```text
Group
└── Sink*
      ├── RealTimeSink
      └── AsyncSink
```

### RealTimeSink

Used for low-latency delivery into another business system.

Example:

```text
Account Group
    -> RealTimeSink
    -> Matching Cluster
```

### AsyncSink

Used for asynchronous delivery into messaging infrastructure.

Example:

```text
Account Group
    -> AsyncSink
    -> Kafka
```

Runtime delivery structures such as:

```text
SinkCursor
DeliveryRecord
RuntimeOutput
RingBuffer
SinkAgent
Retry State
Backpressure State
```

are not part of this domain layer.

They belong to Runtime / Sink detailed design.

---

## 13. Explicitly Excluded

The following concepts are intentionally excluded from this detailed domain model:

```text
Leader
Follower
Candidate
Term
Vote
CommitIndex
AppliedIndex
Replication
ConsensusEngine
ReadIndex
RuntimeOutput
DeliveryRecord
SinkCursor
Agent
Thread
RingBuffer
Transport
Codec
Metrics
Control Plane
```

They are protocol state, runtime components, transport concerns, observability concerns, or management concerns.

The wire-facing `VoteResult` belongs to the [Election protocol design](../05-Code-Level-Design/03-Consensus/01-Election.md), rather than to this domain model. It carries the responder term and a grant flag; reasons for rejection stay inside the election implementation.

---

## 14. Canonical Summary

The detailed domain model is centered around four relationships:

```text
Cluster
├── Group
└── Node

Group
├── Replica*
├── Membership
├── Snapshot*
└── Sink*

Node
└── Replica*

Membership
├── state
├── currentMembers*
└── nextMembers*

Member
├── nodeId
└── role
```

The most important distinction is:

```text
Replica = runtime placement
Member  = consensus configuration
```

This separation keeps the domain model stable while allowing Raft membership transitions, Learners, Joint Consensus, runtime placement, and failure recovery to evolve independently.

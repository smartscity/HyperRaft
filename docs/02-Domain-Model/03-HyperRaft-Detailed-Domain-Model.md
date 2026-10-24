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
    }

    class GroupMembership {
        +configuration: MembershipConfiguration
        +configurationLogIndex: long
    }

    class MembershipConfiguration {
        <<sealed interface>>
    }

    class StableMembership {
        +members: GroupMembershipConfig
    }

    class JointMembership {
        +previous: GroupMembershipConfig
        +next: GroupMembershipConfig
    }

    class GroupMembershipConfig {
        +voters: Set~NodeId~
        +learners: Set~NodeId~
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


    Cluster "1" o-- "0..*" Group : assigns
    Cluster "1" o-- "1..*" Node : hosts

    Group "1" o-- "1..*" Replica : replicated by
    Node "1" o-- "0..*" Replica : hosts
    Replica --> ReplicaRole : runtime role

    Group "1" *-- "1" GroupMembership : membership
    GroupMembership --> MembershipConfiguration : configuration
    StableMembership ..|> MembershipConfiguration
    JointMembership ..|> MembershipConfiguration
    StableMembership --> GroupMembershipConfig : members
    JointMembership --> GroupMembershipConfig : previous and next

    Member --> MembershipRole : role
    Member ..> Node : references by NodeId

    Replica "1" --> "1" Log : local logical log
    Replica "1" --> "1" StateMachine : local execution boundary
    Log "1" *-- "0..*" LogEntry : contains
    StateMachine "1" *-- "1" ApplicationState : owns

    Group "1" o-- "0..*" Snapshot : recovery checkpoints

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

`GroupMembership` describes the effective Raft membership configuration of one Group. Its voter and learner NodeIds determine actual Replica participation. Control Plane Placement computes desired Cluster and Replica Nodes outside Core; a difference becomes a membership change request and takes effect only through the applicable consensus transition.

```text
GroupMembership
├── configuration: StableMembership | JointMembership
├── configurationLogIndex
└── GroupMembershipConfig(voters, learners)
```

The configuration is effective on durable log append, even before commit. Snapshot metadata carries the configuration effective at its included index.

---

### 4.2 MembershipConfiguration

`MembershipConfiguration` is a sealed domain rule: `StableMembership` holds one configuration, and `JointMembership` holds `previous` and `next`. Each `GroupMembershipConfig` has disjoint immutable voter and learner sets with at least one voter. Stable quorum is a strict voter majority; Joint quorum requires both previous and next voter majorities.

---

### 4.3 Member

`Member` is retained for bootstrap configuration compatibility. The effective `GroupMembershipConfig` uses voter and learner `NodeId` sets directly.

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

`MembershipRole` qualifies bootstrap members. A Learner remains a runtime Follower that never campaigns, votes, or leads; voter eligibility comes from the effective `GroupMembership` rule.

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

The following human-facing descriptions are Group-local; LEARNER denotes membership eligibility, not a current ReplicaRole enum value:

```text
Node-1
├── Group-1001 Replica -> LEADER
├── Group-1002 Replica -> FOLLOWER
└── Group-1003 Replica -> LEARNER
```

A Node therefore has no global Leader/Follower role. The [R2 derived role view and DR model](05-Replica-Roles-And-DR.md) makes these descriptions explicit while retaining one authoritative membership and election state. It remains a proposal.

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

A stable configuration contains one `GroupMembershipConfig`.

Example:

```text
StableMembership(
    voters = {A, B, C},
    learners = {}
)
```

In this state, quorum calculations use a strict majority of `voters`.

---

## 7. Joint Membership

During a voter transition, the Group enters `JointMembership`.

Example: adding Node D as a Voter.

```text
JointMembership(
    previous = (voters = {A, B, C}, learners = {D}),
    next = (voters = {A, B, C, D}, learners = {})
)
```

During Joint Consensus:

```text
quorum(previous.voters)
AND
quorum(next.voters)
```

must both be satisfied.

After the transition completes:

```text
StableMembership(next)
```

---

## 8. Role Transition

Role changes use the same `GroupMembershipConfig` values.

Example: promoting Node D from Learner to Voter.

```text
previous.learners contains D
next.voters contains D
```

Example: removing Node C.

```text
previous.voters contains C
next.voters excludes C
```

This avoids fields such as:

```text
currentRole
nextRole
membershipState on Member
```

The old and new configurations are represented by `JointMembership.previous` and `.next`.

---

## 9. Membership Structure

Effective structure:

```java
public record GroupMembership(
        MembershipConfiguration configuration,
        long configurationLogIndex
) {
}
```

Recommended invariants:

- Every configuration has at least one voter and disjoint voter and learner sets.
- Joint `previous` and `next` are valid and have different voter sets.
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

The StateMachine only applies Commands and changes its private state. Runtime derives Command Derived Output after apply; delivery is outside deterministic StateMachine execution.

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

## 12. Runtime delivery boundary

Sink, Command Derived Output, Delivery Records, cursors, retry, replay, and backpressure belong to [Runtime Sink](../05-Code-Level-Design/08-Runtime/05-Sink.md) and the [delivery flow](../06-Core-Flows/14-Sink-Delivery-And-Replay-Flow.md). They are optional integration capabilities, not Core Raft domain entities. StateMachine apply never calls a Sink.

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
Sink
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
└── Snapshot*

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

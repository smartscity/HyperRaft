# HyperRaft Detailed Domain Model

## Purpose

This page owns the detailed domain relationships. The [core topology](02-HyperRaft-Core-Domain-Model.md)
remains Cluster → Group / Node, with a Replica at their intersection. The executable
membership schema is owned by [Core Membership](../05-Code-Level-Design/02-Core/03-Membership.md).

```mermaid
classDiagram
    direction TB
    class Cluster
    class Group
    class Node
    class Replica
    class ReplicaRole {
        <<enumeration>>
        FOLLOWER
        CANDIDATE
        LEADER
    }
    class GroupMembership {
        +MembershipConfiguration configuration
        +long configurationLogIndex
    }
    class MembershipConfiguration {
        <<interface>>
    }
    class StableMembership {
        +GroupMembershipConfig members
    }
    class JointMembership {
        +GroupMembershipConfig previous
        +GroupMembershipConfig next
    }
    class GroupMembershipConfig {
        +Set~NodeId~ voters
        +Set~NodeId~ learners
    }
    class Log
    class LogEntry
    class StateMachine
    class ApplicationState
    class Snapshot
    Cluster "1" o-- "0..*" Group : manages
    Cluster "1" o-- "0..*" Node : manages
    Group "1" o-- "0..*" Replica : replicas
    Node "1" o-- "0..*" Replica : hosts
    Replica --> ReplicaRole : election role
    Replica --> GroupMembership : local effective view
    GroupMembership --> MembershipConfiguration : configuration
    MembershipConfiguration <|.. StableMembership
    MembershipConfiguration <|.. JointMembership
    StableMembership --> GroupMembershipConfig : members
    JointMembership --> GroupMembershipConfig : previous and next
    GroupMembershipConfig ..> Node : references NodeId
    Replica --> Log : local history
    Log "1" *-- "0..*" LogEntry : entries
    Replica --> StateMachine : executes
    StateMachine --> ApplicationState : manages
    Replica "1" o-- "0..*" Snapshot : local checkpoints
    Snapshot ..> Group : identifies checkpoint domain
    Snapshot ..> GroupMembership : metadata at included index
```

## Ownership

- Cluster manages multiple logical Groups and Nodes; it has no global Raft Leader.
- Group is one logical Raft consensus boundary, assigned to exactly one Cluster.
- Node is a running host of multiple Replicas, with a stable identity independent of its endpoint.
- Replica belongs to exactly one Group and runs on exactly one Node. Its local log,
  election, effective configuration view and Snapshot lifecycle have separate runtime owners.
- A control-plane Group may have zero running Replicas. This cardinality does not
  implement online Group creation or permit a zero-voter Raft configuration.

## Usage: desired, actual and effective

| Model | Authority | Meaning |
|---|---|---|
| Desired configuration | Control Placement / bound plan | Intended Group hosting and voter/learner target |
| Actual runtime state | Node lifecycle / Replica sample | Which replicas are hosted, available or recovering |
| Effective Raft membership | Replica-local Snapshot and durable log | Which identities participate in protocol decisions |

An unavailable voter remains in the effective configuration. Discovery resolves
NodeIds to endpoints; neither liveness nor a desired placement rewrites membership.
Replicas may temporarily observe different configuration log positions during replication.

## Membership lifecycle and invariants

`GroupMembership(configuration, configurationLogIndex)` is an immutable local view.
The sealed `MembershipConfiguration` has exactly two forms: Stable with `members`,
or Joint with `previous` and `next`. Each `GroupMembershipConfig` stores immutable,
disjoint `voters` / `learners` NodeId sets with at least one voter. These sets alone
express membership identity; there is no per-node role record or second bootstrap model.

A configuration takes effect on durable local append, including before commitment.
`configurationLogIndex` is that entry's index (zero for initial bootstrap), not a
control revision, term, commit index or snapshot index. Conflict truncation reconstructs
it from the Snapshot baseline and retained entries; compaction may remove that entry
without changing its index in Snapshot metadata.

Joint requires a majority of previous voters **and** a majority of next voters for
election, commit and ReadIndex. Eligibility uses the voter union; learners exclude
any identity voting on either side. Promotion/demotion/removal use configuration
transitions, never a separate mutable identity flag. See the
[membership flow](../06-Core-Flows/11-Membership-Change-Flow.md).

## Replica role lifecycle

`ReplicaRole` is FOLLOWER, CANDIDATE or LEADER. `ReplicaElection` owns the election;
its public role derives CANDIDATE from the existing durable formal `ElectionRound`.
PreVote and self-vote persistence remain FOLLOWER; persistence completion publishes
CANDIDATE before formal requests. Winning the current effective quorum produces
LEADER. Following a leader, a higher term, restore or retry clears candidacy.

A learner remains FOLLOWER internally and cannot campaign, vote, lead or count toward
quorum. Admin's LEARNER/UNKNOWN values are read projections of eligibility/admission,
not additional election roles. Lifecycle and synchronization phases are independent.
See [Leadership](../05-Code-Level-Design/03-Consensus/02-Leadership.md).

## Snapshot lifecycle

A Snapshot logically checkpoints Group state at a completed apply index, but its
physical capture, storage, transfer, installation, recovery and cleanup are local
to the Replica on a Node. Same-Group Replicas can retain different Snapshot indexes.
`SnapshotService` is a Node-local facade; its `SnapshotGroup` entry identifies the
one local Replica of that Group. It is not a cluster-global Snapshot owner.

Storage uses the existing Node/Group directory. `Snapshot` contains identity and
included index/term; `SnapshotDescriptor` adds payload length and the membership at
that boundary. These are existing metadata layers, not duplicate checkpoint entities.
Publication precedes compaction/activation; restart reconciles the durable boundary.
See [Snapshot schema](../05-Code-Level-Design/02-Core/07-Snapshot.md),
[capture](../06-Core-Flows/12-Snapshot-Capture-Flow.md) and
[install](../06-Core-Flows/13-Snapshot-Install-And-Catchup-Flow.md).

## StateMachine and ApplicationState

Replica executes a StateMachine; the StateMachine manages ApplicationState through
ordinary associations. The application defines allocation, sharing of immutable
resources, persistence and disposal. Mutable business state must remain isolated per
Replica; shared State stripes do not imply shared business state. Apply is ordered,
replay deterministic, and capture/restore serialized with apply and query. This
refactor does not change [StateMachine or StateFactory APIs](../05-Code-Level-Design/02-Core/06-State.md).

## Related boundaries

Endpoint resolution belongs to Discovery; file formats to Storage; bounded execution
to Runtime; desired placement to Control. [Runtime Sink](../05-Code-Level-Design/08-Runtime/05-Sink.md)
and [cross-Cluster DR](05-Replica-Roles-And-DR.md) remain separately scoped designs.

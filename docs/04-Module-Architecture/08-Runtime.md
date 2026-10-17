# 04.08 hyperraft-runtime

## Responsibility

Owns per-Group Raft execution and the shared State apply, Snapshot and
recovery orchestration. It consumes Core values and Consensus/Replication
decisions, but leaves file formats to Storage, wire codecs to Transport, and
Server/Client lifecycles to their owners.

| Package | Current owner |
| --- | --- |
| `io.hyperraft.runtime.replica` | `ReplicaRuntime` facade, `ReplicaAgent`/`ReplicaInbox`, election/replication/read/leadership/membership flows, topology and peer channel. |
| `.replica.readindex` | Bounded ReadIndex requests, batches and correlated quorum rounds. |
| `.membership` | Effective log-backed membership view and refresh. |
| `.state` | `ApplyCoordinator`, `ApplyGroupRoster`, `ApplyGroup`, fixed `StateStripe` workers, ordered queries and Snapshot callbacks. |
| `.snapshot`, `.recovery` | Snapshot capture/install orchestration and committed replay. |
| `.peer`, `.config`, `.failure` | Peer payload adaptation, runtime settings and typed failure categories. |

A Replica agent serializes protocol mutations. Server assembly supplies
resolved peer Endpoints through `ReplicaTopology`; Runtime does not import
Discovery or Client. `GroupMembership` from Core is the effective Raft rule;
only durable membership log transitions replace it. The Core
`StateMachineFactory` is bound by Server, while Runtime receives the resulting
Group-local StateMachine and controls its ordered callbacks. A Group joins an
existing State stripe; no thread or executor is created per Group. Queues,
timers, inflight sends and admission credits remain bounded at their owners.

Direct HyperRaft dependencies are Consensus, Core, Observability,
Replication, Storage, Tools, and Transport. The [Package Map](13-Package-Map.md)
owns dependency direction. Runtime records metrics through non-authoritative
facets; it does not import Prometheus, Micrometer, or Aeron types.

`PendingApplyResults` and `WriteApplication` own bounded ephemeral local write
result correlation in `.state`; the [typed-result review](../engineering/Typed-Write-Result-Review.md)
owns their invariants. No business result cache or Sink is added to Raft state.


## Retained earlier design text

The material below is retained for traceability. Current implementation facts
above take precedence; retaining a sketch does not approve or implement it,
and this alignment does not declare Architecture Freeze.

<details>
<summary>Earlier design text (preserved verbatim)</summary>

# 04.08 hyperraft-runtime

## Responsibility

Owns Server-side runtime state and execution-flow orchestration.

## Package Layout

```text
io.hyperraft.runtime
├── group
│   ├── GroupRuntime
│   ├── read
│   │   └── ReadIndexService
│   └── flow
│       ├── WriteFlow
│       ├── ReadFlow
│       └── MembershipChangeFlow
│
├── replica
│   ├── ReplicaRuntime
│   └── flow
│       ├── ApplyCommittedFlow
│       ├── FollowerAppendFlow
│       └── RoleTransitionFlow
│
├── state
│   └── StateExecutor
│
├── storage
│   └── StorageCoordinator
│
├── snapshot
│   ├── SnapshotService
│   └── SnapshotGroup
│
├── sink
│   ├── Sink
│   ├── RealTimeSink
│   ├── AsyncSink
│   ├── SinkRuntime
│   └── flow
│       ├── DeliveryFlow
│       ├── RetryFlow
│       └── ReplayFlow
│
└── recovery
    ├── ReplicaRecovery
    ├── RecoveryResult
    └── RecoveryFailure
```

## Boundary

Does not redefine:

```text
Core domain model
Consensus rules
Replication rules
Transport implementation
Storage implementation
```

Runtime responsibilities follow:

```text
Runtime     = runtime state + entry point
Flow        = use-case / protocol-flow orchestration
Coordinator = cross-component coordination
Executor    = focused execution capability
```

The restart path is owned by `runtime.recovery.ReplicaRecovery`. It validates
persisted metadata and the latest Group Snapshot, restores the fresh
StateMachine if a Snapshot exists, then replays only the committed log tail
before protocol admission. Without a Snapshot it replays the committed prefix.
`RecoveryResult` is an immutable handoff to the election and apply owners. File
integrity and atomic replacement remain Storage responsibilities.

## Dependencies

```text
hyperraft-runtime
├── hyperraft-core
├── hyperraft-discovery
├── hyperraft-consensus
├── hyperraft-replication
├── hyperraft-storage
├── hyperraft-transport
└── hyperraft-tools
```

## Design Notes

Runtime uses Core `ReadConsistency` for reads, `io.hyperraft.core.membership.command.MembershipChange` for membership requests, and `io.hyperraft.discovery.HyperRaftDiscovery.registry()` to resolve effective replication peer `NodeId` values to `Node.endpoint()` before Transport calls. It does not depend on Client or redefine these shared types. Registry topology cannot grant votes or change Membership.

`io.hyperraft.runtime.sink` owns the optional Sink contracts and their Delivery/Replay runtime. Core contains neither Sink nor Delivery types. Runtime derives Command Derived Output after committed StateMachine apply; Sink processing never runs inside deterministic apply.

At local Group/Replica creation, Server assembly calls its shared `StateMachineFactory.create(groupId)` once only after effective Membership confirms the local Node hosts that Group. Runtime owns the distinct instance's lifecycle and recovery without importing the Server-owned factory type; an unhosted Group creates no Replica, StateMachine, or Group directory.

```text
WriteFlow
= Group write orchestration

ReadFlow
= Group read orchestration
= LINEARIZABLE / LOCAL

ReadIndexService
= per-Group LINEARIZABLE read admission and batching on existing ReplicaAgent execution
= no dedicated thread or second read lifecycle

MembershipChangeFlow
= Group membership-change orchestration

FollowerAppendFlow
= inbound follower replication orchestration
= replication -> storage -> response

SnapshotService / SnapshotGroup
= one active local capture per Group, durable save, then prefix compaction

LeaderSnapshotFlow / SnapshotTransferSession
= per-follower bounded transfer and retry on the Replica owner

FollowerSnapshotFlow / SnapshotInstallSession
= temporary receive, validation, durable publish, State stripe activation
```

If a Flow becomes only a trivial delegate, remove it instead of preserving symmetry.

</details>

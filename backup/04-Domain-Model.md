# HyperRaft Domain Model

This document defines stable domain entities, data structures, and ownership.

## Layer Boundary

```text
API
Header / Request / Response / LogPosition / RequestStatus

Application
StateMachine / Command / Query / Result / Snapshot

Raft / Platform
Cluster / Node / Group / Replica
Log / LogEntry
GroupMembership / StableMembership / JointMembership / Members
Snapshot / Recovery
```


## Cluster / Node / Group / Replica

```text
Cluster = HyperRaft cluster boundary
Node    = HyperRaft server / process
Group   = independent logical Raft group
Replica = one Group's local replica on one Node
```

A Replica is identified by:

```text
Replica = (GroupId, NodeId)
```

One Replica belongs to exactly one Group.

One Node may host many Replicas.

One Group spans multiple Nodes through multiple Replicas.

### Node

A Node represents one HyperRaft server / process.

Core data includes:

```text
Node
├── nodeId
└── endpoint
    ├── host
    └── port
```

`nodeId` is the stable Node identity.

`endpoint` is the current network location used by HyperRaft nodes to communicate.

Identity and location are separate concepts: changing a Node's host or port does not change its NodeId or Group membership.

### Endpoint

`Endpoint` is a network-address value object:

```text
Endpoint
├── host
└── port
```

The current model defines one HyperRaft communication endpoint per Node.

Additional client or administration endpoints may be introduced later when those interfaces are designed.

### Node Discovery

Node location is resolved through a discovery boundary:

```text
NodeId
  ↓
NodeDiscovery
  ↓
Endpoint
```

The default implementation uses static bootstrap configuration.

`NodeDiscovery` is an SPI so deployments may later provide registry-backed or Control-Plane-backed discovery.

Discovery answers:

> Where is this Node?

It does not decide Group membership.

### Discovery / Membership Boundary

```text
Group.Membership
        │
        └── NodeId[]
               │
               ▼
         NodeDiscovery
               │
               ▼
           Endpoint
               │
               ▼
           Transport
```

`GroupMembership` is the Group's one authoritative effective rule; its Stable/Joint configuration contains one or two immutable `Members` lists. `Members` alone has no version or transition state.

`NodeDiscovery` resolves where those Nodes can currently be reached.

A discovery change does not automatically add or remove a Node from a Group. Group membership changes are committed through the Raft membership protocol.

### Replica

A Replica represents one Group's local Raft state on one Node.

Core state includes:

- `groupId`
- `nodeId`
- `role`
  - `LEADER`
  - `FOLLOWER`
  - `CANDIDATE`
  - `LEARNER`
- `currentTerm`
- `votedFor`
- local `Log`
- `commitIndex`
- `appliedIndex`


## State

`State` is application-defined business state.

Examples may include account, balance, position, order, or any application-defined structure.

Each Group-local `StateMachine` owns its private application State; `StateAgent` controls that instance's lifecycle.

## Command

`Command` represents an application state change.

Core data includes:

- application payload
- optional idempotency identity


## Query

A Query represents an application state read.

Core data includes:

- query payload
- consistency requirement

A Query does not enter the Raft Log.

## Log

`Log` is the ordered logical Raft log owned by one Group.

Each Group owns an independent Log.

LogEntry index is monotonically increasing within that Group.

A logical LogEntry is identified by:

```text
(GroupId, index)
```


## LogEntry

`LogEntry` is one record inside a Log.

Core data includes:

- `index`
- `term`
- `kind`
- `payload`

`index` is the entry position within its Group Log.

`term` identifies the Raft leadership term in which the entry was created.

`kind` identifies the semantic type of the entry.

`payload` contains the corresponding entry data.


## GroupMembership / Members

`GroupMembership` owns the effective Stable/Joint configuration and its configuration-log index. `Members` is just one voter/learner list; Joint evaluates old and new majorities separately. See [field definitions](07-Data-Structures/consensus/14-GroupMembership.md).

## StateMachine ownership

The business supplies `Supplier<? extends StateMachine>` through GroupRegistration. For each local Group replica, StateAgent creates a distinct StateMachine, calls `initialize()`, restores a verified snapshot if available, replays proven committed entries, opens service only after readiness, and eventually calls `close()`. The instance owns its state, capture strategy, restore logic and resource release. Construction or recovery failure closes the instance and cannot expose its empty or partial state. No generic state parameter or separate state owner is part of the public API. See the [authoritative interface](07-Data-Structures/application/16-StateMachine.md) and [lifecycle](14-Code-Level-Design/14-Recovery-Shutdown.md).

## Snapshot

`Snapshot` is only the stable business-state value produced by `StateMachine.capture()` and consumed by `StateMachine.restore(snapshot)`. It does not contain Raft or persistence metadata.

Logical structure:

```text
Snapshot (business state only)

Runtime SnapshotMetadata
├── snapshotId
├── logIndex / term / appliedIndex
├── effective GroupMembership
└── recovery profile and section boundaries
```

Runtime binds the business value to the exact applied Log position, term and effective GroupMembership in [SnapshotMetadata](07-Data-Structures/snapshot/22-SnapshotMetadata.md). Storage persists an encoded artifact and manifest; neither structure is passed to business code.

The Snapshot content is opaque to Raft semantics.

Its physical representation may be copied state, immutable state, COW state, MVCC state, off-heap state, or another representation selected by the StateMachine implementation.


## StateMachine

`StateMachine` defines application behavior and owns its private state:

```java
interface StateMachine extends AutoCloseable {
    void initialize();
    void apply(Command<?> command);
    Result<?> query(Query<?> query);
    Snapshot capture();
    void restore(Snapshot snapshot);
    void close();
}
```

```text
GroupRegistration: Supplier<? extends StateMachine>
        │ one distinct instance per local Group
        ▼
StateAgent lifecycle owner
        │
        ▼
StateMachine (private State)
  ├── initialize / restore / close
  ├── apply
  ├── query
  └── capture → Snapshot → close before StateMachine.close
        │
        ▼
Snapshot
```


## Open Design Decisions

1. Whether `Command` and `Query` need a common abstraction.
2. The exact boundary between `Command` and `LogEntry`.
3. The implementation-specific COW / MVCC / off-heap capture strategy behind StateMachine.
4. The future Schema / DSL representation built behind StateMachine.

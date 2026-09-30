# HyperRaft Domain Model

This document defines stable domain entities, data structures, and ownership.

## Layer Boundary

```text
API
Request / Response

Application
State / Command / Query / StateMachine / ManagedState

Raft / Platform
Cluster / Node / Group / Replica
Log / LogEntry
Membership / GroupMembershipConfig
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

`GroupMembershipConfig` defines which Nodes belong to a Group.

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

In the default model, HyperRaft manages the lifecycle of this State through `ManagedState`.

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


## Membership / GroupMembershipConfig

Membership defines the Nodes participating in a Group.

GroupMembershipConfig represents one membership generation, including voters and learners.

## ManagedState

`ManagedState` is the HyperRaft-owned lifecycle boundary around application State.

It is responsible for:

- owning the active application State;
- providing the State used by StateMachine;
- capturing a recoverable Snapshot;
- restoring State from Snapshot;
- releasing state resources.

The default ManagedState implementation is provided by HyperRaft.

Advanced implementations may customize state representation and capture strategy while preserving the same lifecycle and recovery invariants.

## Snapshot

`Snapshot` represents the complete recoverable state of a Group at an exact Log position.

Logical structure:

```text
Snapshot
├── index
├── term
├── configuration
└── applicationState
```

- `index`: the last Log index represented by the Snapshot.
- `term`: the term of the LogEntry at that index.
- `configuration`: the GroupMembershipConfig (plus joint-state metadata if applicable) at that position.
- `applicationState`: the application state required for recovery.

`applicationState` is opaque to Raft semantics.

Its physical representation may be copied state, immutable state, COW state, MVCC state, off-heap state, or another representation selected by the ManagedState implementation.


## StateMachine

`StateMachine` defines application behavior:

```java
interface StateMachine<S> {
    void apply(S state, Command command);
    Response query(S state, Query query);
}
```

`StateMachine` does not own state lifecycle.

`ManagedState` supplies and manages State.

```text
StateMachine
  ├── apply
  └── query
        │
        ▼
ManagedState
  ├── State
  ├── capture
  ├── restore
  └── release
        │
        ▼
Snapshot
```


## Open Design Decisions

1. Whether `Command` and `Query` need a common abstraction.
2. The exact boundary between `Command` and `LogEntry`.
3. The advanced ManagedState SPI for COW / MVCC / off-heap / custom state implementations.
4. The future Schema / DSL representation built on ManagedState.

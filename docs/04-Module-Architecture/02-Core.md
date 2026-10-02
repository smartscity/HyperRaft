# 04.02 hyperraft-core

## Responsibility

Owns HyperRaft stable domain models, domain contracts, and shared protocol envelopes.

## Package Layout

```text
io.hyperraft.core
├── identity
│   ├── ClusterId
│   ├── NodeId
│   ├── GroupId
│   └── SnapshotId
│
├── endpoint
│   └── Endpoint
│
├── cluster
│   ├── Cluster
│   ├── Node
│   ├── Group
│   └── Replica
│
├── membership
│   ├── model
│   │   ├── Membership
│   │   ├── MembershipState
│   │   ├── Member
│   │   └── MembershipRole
│   └── command
│       ├── MembershipChange
│       └── MembershipChangeType
│
├── command
│   ├── Command
│   └── WriteResult
│
├── query
│   ├── Query
│   └── ReadConsistency
│
├── log
│   ├── Log
│   └── LogEntry
│
├── state
│   ├── StateMachine
│   └── ApplicationState
│
├── snapshot
│   └── Snapshot
│
├── sink
│   ├── Sink
│   ├── RealTimeSink
│   └── AsyncSink
│
└── protocol
    ├── Request
    ├── Response
    ├── MessageHeader
    └── ResponseStatus
```

## Boundary

`hyperraft-core` contains stable domain types and shared protocol models only.

It does not contain:

```text
Agent
Thread
Queue
RingBuffer
Transport implementation
Storage implementation
Runtime orchestration
Consensus algorithm
Metrics
Control Plane
```

`WriteResult` is the shared result model for committed writes and may be used by Runtime, Client, and `Response<WriteResult>`.

`protocol` defines transport-neutral request/response envelopes only.

`MessageHeader` carries `requestId`, `clusterId`, and `groupId`. A non-null `groupId` identifies a Group request; a null `groupId` identifies a Cluster/Node request. Sender identities belong in their Raft payloads; Routing/Transport selects the target Core `Endpoint`.

`io.hyperraft.core.endpoint.Endpoint` is the single shared address model (`host`, `port`). `io.hyperraft.core.cluster.Node` consists of `NodeId` and that `Endpoint`; it does not carry registry settings or Aeron stream/MTU settings. Discovery resolves where a Node is, while Transport uses its Endpoint to access it.

`ClusterId` is a stable String identity; `GroupId` remains a stable 64-bit identity. Core `Membership` represents effective Group membership, not desired Placement. Placement scheduling belongs to the Control Plane; Node discovery belongs to the separate Discovery module.

The separate `hyperraft-discovery` module owns `HyperRaftDiscovery` and `Registry`, reusing Core `ClusterId`, `Node`, `NodeId`, and `Endpoint`. It supplies topology facts, not Group routing or Replica roles. `ReadConsistency` remains in Core query; current membership state belongs to `core.membership.model`, while change requests belong to `core.membership.command`. Consensus and Runtime consume these shared values without redefining them.

Transport encoding, network I/O, connection handling, and protocol-specific codecs remain outside `hyperraft-core`.

## Dependencies

```text
hyperraft-core
├── JDK
└── hyperraft-tools
```

Other HyperRaft modules may depend on `hyperraft-core`.

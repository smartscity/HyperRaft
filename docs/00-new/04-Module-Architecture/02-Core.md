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
│   ├── Membership
│   ├── MembershipState
│   ├── Member
│   └── MemberRole
│
├── command
│   ├── Command
│   └── WriteResult
│
├── query
│   └── Query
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

`io.hyperraft.core.endpoint.Endpoint` is the single shared address model (`host`, `port`). `io.hyperraft.core.cluster.Node` consists of `NodeId` and that `Endpoint`; it does not carry registry settings or Aeron stream/MTU settings. Discovery resolves where a Node is, while Transport uses its Endpoint to access it.

Transport encoding, network I/O, connection handling, and protocol-specific codecs remain outside `hyperraft-core`.

## Dependencies

```text
hyperraft-core
├── JDK
└── hyperraft-tools
```

Other HyperRaft modules may depend on `hyperraft-core`.
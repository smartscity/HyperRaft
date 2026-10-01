# 04.02 hyperraft-core

## Responsibility

Owns HyperRaft stable domain models and domain contracts.

## Package Layout

```text
io.hyperraft.core
├── identity
│   ├── ClusterId
│   ├── NodeId
│   ├── GroupId
│   └── SnapshotId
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
│   └── Command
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
└── sink
    ├── Sink
    ├── RealTimeSink
    └── AsyncSink
```

## Boundary

`hyperraft-core` contains stable domain types only.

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

## Dependencies

```text
hyperraft-core
├── JDK
└── hyperraft-tools
```

Other HyperRaft modules may depend on `hyperraft-core`.
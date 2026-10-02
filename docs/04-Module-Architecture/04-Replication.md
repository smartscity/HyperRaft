# 04.04 hyperraft-replication

## Responsibility

Owns Leader-to-Follower log replication behavior.

## Package Layout

```text
io.hyperraft.replication
├── Replication
├── ReplicationResult
│
├── leader
│   └── LeaderReplication
│
├── follower
│   └── FollowerReplication
│
├── progress
│   ├── ReplicationProgress
│   └── ReplicationProgressTracker
│
└── conflict
    ├── LogConflict
    └── ConflictResolver
```

## Boundary

Does not contain:

```text
Request / Response envelope
Consensus decision
Transport implementation
WAL / fsync implementation
StateMachine execution
Snapshot storage
Runtime orchestration
```

Shared protocol envelopes remain in:

```text
io.hyperraft.core.protocol
├── Request
├── Response
├── MessageHeader
└── ResponseStatus
```

Replication messages use:

```text
Request<Replication>
Response<ReplicationResult>
```

## Dependencies

```text
hyperraft-replication
├── hyperraft-core
├── hyperraft-consensus
├── hyperraft-storage
├── hyperraft-transport
├── hyperraft-tools
└── hyperraft-observability
```

## Design Notes

`LeaderReplication.next(...)` produces the next `Replication` payload based on `ReplicationProgress`.

`FollowerReplication.accept(...)` handles follower-side replication semantics and returns `ReplicationResult`.

`ReplicationProgressTracker.advance(...)` moves replication progress forward.

`ReplicationProgressTracker.rewind(...)` moves `nextIndex` backward after conflict.

Inbound request orchestration belongs to Runtime. Replication must not absorb storage scheduling or response-flow coordination.

Replication tracks peers by Core `NodeId`; when a peer needs a network address, Runtime reads the current `io.hyperraft.discovery.Registry.nodes()` topology and obtains the Core `Node.endpoint()` for Transport. A missing Node blocks peer communication; Registry cannot change effective Membership. Replication depends on neither Client nor Discovery directly.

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
│   ├── LeaderReplication
│   └── ReplicationPlan
│
├── follower
│   ├── FollowerReplication
│   └── AppendDecision
│
├── progress
│   ├── ReplicationProgress
│   └── ReplicationProgressTracker
│
├── conflict
│   ├── LogConflict
│   └── ConflictResolver
│
└── catchup
    ├── CatchUpPlan
    └── CatchUpState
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

`FollowerReplication` owns follower-side replication behavior and decisions.

Inbound request orchestration belongs to Runtime. Replication must not absorb storage scheduling or response-flow coordination.

# 04.04 hyperraft-replication

## Responsibility

Owns Leader-to-Follower log replication behavior.

## Package Layout

```text
io.hyperraft.replication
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
Consensus decision
Transport implementation
WAL / fsync implementation
StateMachine execution
Snapshot storage
Runtime Agent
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

# 04.08 hyperraft-runtime

## Responsibility

Owns Server-side runtime state and execution-flow orchestration.

## Package Layout

```text
io.hyperraft.runtime
├── group
│   ├── GroupRuntime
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
│   └── SnapshotCoordinator
│
├── sink
│   ├── SinkRuntime
│   └── flow
│       ├── DeliveryFlow
│       ├── RetryFlow
│       └── ReplayFlow
│
└── recovery
    └── RecoveryCoordinator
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

## Dependencies

```text
hyperraft-runtime
├── hyperraft-core
├── hyperraft-consensus
├── hyperraft-replication
├── hyperraft-storage
├── hyperraft-transport
├── hyperraft-tools
└── hyperraft-observability
```

## Design Notes

```text
WriteFlow
= Group write orchestration

ReadFlow
= Group read orchestration
= LINEARIZABLE / FOLLOWER

MembershipChangeFlow
= Group membership-change orchestration

FollowerAppendFlow
= inbound follower replication orchestration
= replication -> storage -> response

SnapshotCoordinator
= capture / persist / restore / install
```

If a Flow becomes only a trivial delegate, remove it instead of preserving symmetry.
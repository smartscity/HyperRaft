# 04.08 hyperraft-runtime

## Responsibility

Owns Server-side runtime state and execution-flow orchestration.

## Package Layout

```text
io.hyperraft.runtime
├── group
│   ├── GroupRuntime
│   ├── GroupRuntimeContext
│   └── flow
│       ├── WriteFlow
│       ├── LinearizableReadFlow
│       ├── FollowerReadFlow
│       ├── MembershipChangeFlow
│       └── SnapshotFlow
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
FollowerAppendFlow
= inbound follower append use-case orchestration
= replication decision -> storage -> response

SnapshotFlow
= Group-level snapshot use case

SnapshotCoordinator
= snapshot capability orchestration
= capture / persist / restore / install
```

If a Flow becomes only a trivial delegate, remove it instead of preserving symmetry.

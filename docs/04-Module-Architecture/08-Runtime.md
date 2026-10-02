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
├── hyperraft-discovery
├── hyperraft-consensus
├── hyperraft-replication
├── hyperraft-storage
├── hyperraft-transport
├── hyperraft-tools
└── hyperraft-observability
```

## Design Notes

Runtime uses Core `ReadConsistency` for reads, `io.hyperraft.core.membership.command.MembershipChange` for membership requests, and `io.hyperraft.discovery.HyperRaftDiscovery.registry()` to resolve effective replication peer `NodeId` values to `Node.endpoint()` before Transport calls. It does not depend on Client or redefine these shared types. Registry topology cannot grant votes or change Membership.

At local Group/Replica creation, Server assembly calls its shared `StateMachineFactory.create(groupId)` once only after effective Membership confirms the local Node hosts that Group. Runtime owns the distinct instance's lifecycle and recovery without importing the Server-owned factory type; an unhosted Group creates no Replica, StateMachine, or Group directory.

```text
WriteFlow
= Group write orchestration

ReadFlow
= Group read orchestration
= LINEARIZABLE / LOCAL

MembershipChangeFlow
= Group membership-change orchestration

FollowerAppendFlow
= inbound follower replication orchestration
= replication -> storage -> response

SnapshotCoordinator
= capture / persist / restore / install
```

If a Flow becomes only a trivial delegate, remove it instead of preserving symmetry.

# 04.12 hyperraft-control-plane

## Responsibility

Owns pure desired Placement calculation and bounded reconciliation of that
immutable target with observed Raft and Replica state. Management APIs, CLI,
and automatic scheduling remain later phases.

## Package Layout

```text
io.hyperraft.control
├── placement
│   ├── PlacementPlanner
│   ├── PlacementInput
│   ├── GroupPlacementTarget
│   └── PlacementPlan
│
├── rebalance
│   ├── RebalancePlanner
│   ├── RebalanceAction
│   ├── RebalanceExecutor
│   ├── RebalanceAdministration
│   └── RebalanceClientAdministration
│
├── api
│   └── AdminApi
│
├── cli
│   └── HyperRaftCli
│
├── cluster
│   └── ClusterManagement
│
├── node
│   └── NodeManagement
│
├── group
│   └── GroupManagement
│
├── membership
│   └── MembershipManagement
│
├── leadership
│   └── LeadershipManagement
│
└── diagnostics
    └── DiagnosticsManagement
```

## Boundary

Does not access Server internals directly.

All Server operations go through `hyperraft-client`.

The Placement package does not depend on Client, Discovery, Runtime,
Server, Aeron, or a Rebalance Executor. It receives immutable Node and Group
views from its caller and returns desired state without I/O, threads, or
Membership mutation. The Rebalance adapter uses the bounded Client control
endpoint to query every configured Node and route one action at a time. A
missing Node response prevents convergence from being declared. Admin RPC is
an internal trusted-cluster surface; deployment must restrict its access.
Control Plane does not reimplement:

```text
Routing
Retry
Leader discovery
Transport
Protocol codec
Connection handling
```

## Dependencies

```text
hyperraft-control-plane
├── hyperraft-core
├── hyperraft-tools
├── hyperraft-client
└── hyperraft-transport (typed Admin commands and observations)
```

`hyperraft-client` owns routed control requests; the pure Planner itself
remains independent of Client.

Future Membership management may use the reviewed Core Membership command
boundary; no such workflow or Consensus dependency is introduced by this
Placement MVP.

The current `PlacementPlanner` computes only Replica-Node targets within one
Cluster using the [placement policy](../03-Configuration/04-Group-Placement.md).
Group-to-Cluster assignment remains the documented sorted complete-Group rule;
future `GroupManagement` will compose that rule with the Planner. Desired-state
persistence, automatic scheduling, cross-Cluster migration, and Leader balance
remain future Control Plane workflows. Desired reassignment
cannot replace persisted Membership.

For multi-Cluster Client requests, the internal `ClientRouter` must track the Group's observed current `ClusterId` and Replica targets separately from Discovery's static Registry topology. Current assignment is based on effective Group state, never uncommitted desired Placement; the receiving Server still validates `MessageHeader.clusterId`. The Control Plane's desired-placement calculation is not a Client routing authority.

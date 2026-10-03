# 04.12 hyperraft-control-plane

## Responsibility

Owns desired Placement calculation and, in later phases, operational
management APIs, CLI, and management workflows. The current MVP implements
only the pure `io.hyperraft.control.placement` package.

## Package Layout

```text
io.hyperraft.control
├── placement
│   ├── PlacementPlanner
│   ├── PlacementInput
│   ├── GroupPlacementTarget
│   └── PlacementPlan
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

The current Placement package does not depend on Client, Discovery, Runtime,
Server, Aeron, or a Rebalance Executor. It receives immutable Node and Group
views from its caller and returns desired state without I/O, threads, or
Membership mutation. Control Plane does not reimplement:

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
hyperraft-control-plane (current Placement MVP)
└── hyperraft-core

future management composition may also depend on Client and Tools
```

`hyperraft-client` will be the downstream integration boundary for future
control operations; the current pure Planner needs no Client dependency.

Future Membership management may use the reviewed Core Membership command
boundary; no such workflow or Consensus dependency is introduced by this
Placement MVP.

The current `PlacementPlanner` computes only Replica-Node targets within one
Cluster using the [placement policy](../03-Configuration/04-Group-Placement.md).
Group-to-Cluster assignment remains the documented sorted complete-Group rule;
future `GroupManagement` will compose that rule with the Planner. Rebalance,
Membership coordination, persistence of desired state, cross-Cluster migration,
and Leader balance remain future Control Plane workflows. Desired reassignment
cannot replace persisted Membership.

For multi-Cluster Client requests, the internal `ClientRouter` must track the Group's observed current `ClusterId` and Replica targets separately from Discovery's static Registry topology. Current assignment is based on effective Group state, never uncommitted desired Placement; the receiving Server still validates `MessageHeader.clusterId`. The Control Plane's desired-placement calculation is not a Client routing authority.

# 04.12 hyperraft-control-plane

## Responsibility

Owns operational management APIs, CLI, and management workflows.

## Package Layout

```text
io.hyperraft.control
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
├── hyperraft-client
├── hyperraft-core
└── hyperraft-tools
```

`hyperraft-client` is the primary downstream integration boundary for all control operations.

Membership operations use `io.hyperraft.core.membership.command.MembershipChange`; Control Plane does not depend on Consensus.

Existing `ClusterManagement` owns Cluster-to-Node topology; existing `GroupManagement` computes desired Group-to-Cluster and Replica-Node placement using the [placement policy](../03-Configuration/04-Group-Placement.md). The Control Plane compares that desired placement with effective Core `Membership` and asks `MembershipManagement` to coordinate reviewed `MembershipChange` transitions through Joint Consensus. It does not publish or persist a desired-placement snapshot in this version. Cross-Cluster migration and Leader balance remain future Control Plane workflows; desired reassignment cannot replace persisted Membership. `LeadershipManagement` handles Group-local leadership transfer, never a Cluster-global election.

For multi-Cluster Client requests, the internal `ClientRouter` must track the Group's observed current `ClusterId` and Replica targets separately from Discovery's static Registry topology. Current assignment is based on effective Group state, never uncommitted desired Placement; the receiving Server still validates `MessageHeader.clusterId`. The Control Plane's desired-placement calculation is not a Client routing authority.

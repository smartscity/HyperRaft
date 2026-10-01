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

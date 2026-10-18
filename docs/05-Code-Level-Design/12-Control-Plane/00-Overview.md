# 05.12 hyperraft-control-plane

The module owns the pure [Placement Planner](02-Placement.md), the bounded
[Rebalance Executor](03-Rebalance.md), and the current
[Management MVP](04-Management-MVP.md), including the additive
[management read model](06-Management-Read-Model.md). Management uses the existing Client
Admin boundary; its operation status and desired intent never replace Raft
actual state.

```text
io.hyperraft.control
├── placement
├── rebalance
├── security
├── observation
├── operation
├── api
├── cli
├── cluster
├── node
├── group
├── membership
├── leadership
└── diagnostics
```

[Lifecycle design review](07-Deferred-Lifecycle-Contracts.md) contains the
R2 proposals for an inbuilt Raft catalog, safe bootstrap, fixed-plan online
Rebalance and independent-Cluster standby replication/disaster recovery.
They are IN_REVIEW and unimplemented; external etcd is excluded.
Control multi-instance high availability is deferred; this is not Architecture
Freeze approval. Current API and runtime behavior remain unchanged.

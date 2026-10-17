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
2026-10-18 proposals for an authoritative Group catalog, safe bootstrap and
cross-Cluster migration/routing. They are NEEDS_REVIEW and unimplemented.
Control multi-instance high availability is deferred; this is not Architecture
Freeze approval. Current API and runtime behavior remain unchanged.

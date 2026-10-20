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
R3 proposals for an inbuilt Raft catalog, safe bootstrap, fixed-plan online
Rebalance, per-Group AZ/Region protection and independent-Cluster DR.
They are IN_REVIEW and unimplemented; external etcd is excluded.
Control multi-instance high availability is deferred; this is not Architecture
Freeze approval. Current API and runtime behavior remain unchanged.
Multi-AZ/DR implementation is deferred. The [capability review queue](14-Capability-Review-Queue.md)
separates the next control-feature reviews from future topology implementation.

The [S1.4 review](15-Learner-And-Single-Transfer-Review.md) links the
[Replica state API](16-Replica-State-API.md) and
[single-transfer recovery contract](17-Leadership-Transfer-Operations.md).
They specify proposed behavior and compatibility changes, not implemented endpoints.
The review distinguishes established role/single-attempt decisions from pending
contracts and implementation gaps. Manual leadership transfer and Rebalance
remain separate capabilities; MGT column and progress wording is design-only.
S1.4 explains when explicit term recovery is needed, how it can interrupt writes,
and why declining it can leave governance blocked while business traffic continues.
Its recovery behavior is approved only as a last manual resort, never automatic,
with write-impact disclosure before execution; implementation is not authorized.

The approved [S2.1 behavior](18-Rebalance-Preview-Execution-Review.md) covers previewed
effects, immutable plan execution, dependency drift, transient failures, and partial
completion. [Rebalance](03-Rebalance.md) owns those rules. Single-Control plan
storage replaces the earlier catalog dependency; no implementation is authorized.
The current [S2.2 review](21-Rebalance-Durability-Recovery-Review.md) links the
[plan API](19-Rebalance-Plan-API.md), [durable intent](20-Rebalance-Plan-Persistence.md),
and server-side version/ticket contracts. It defines restart and uncertain-result
recovery without blind replay; concrete API, wire and hosting-format changes
remain IN_REVIEW and unimplemented.

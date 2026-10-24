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
Multi-AZ, DR and bootstrap remain under review and unimplemented; external etcd is excluded.
Control multi-instance high availability is deferred; this is not Architecture
Freeze approval. S1/S2 implementation is separately authorized; its current
scope and validation are tracked in the [implementation record](22-S1-S2-Implementation.md).
Multi-AZ/DR implementation is deferred. The [capability review queue](14-Capability-Review-Queue.md)
separates the next control-feature reviews from future topology implementation.

The [S1.4 review](15-Learner-And-Single-Transfer-Review.md) links the
[Replica state API](16-Replica-State-API.md) and
[single-transfer recovery contract](17-Leadership-Transfer-Operations.md).
S1 state endpoints are committed; ticketed transfer and recovery endpoints are
implemented in the active batch; current validation and delivery status are in the implementation record.
The review distinguishes established role/single-attempt decisions from pending
contracts and implementation gaps. Manual leadership transfer and Rebalance
remain separate capabilities; MGT presents one sampled role and independent catch-up evidence.
S1.4 explains when explicit term recovery is needed, how it can interrupt writes,
and why declining it can leave governance blocked while business traffic continues.
Its recovery behavior is approved only as a last manual resort, never automatic,
with write-impact disclosure before execution.

The approved [S2.1 behavior](18-Rebalance-Preview-Execution-Review.md) covers previewed
effects, immutable plan execution, dependency drift, transient failures, and partial
completion. [Rebalance](03-Rebalance.md) owns those rules. Single-Control plan
storage replaces the earlier catalog dependency; implementation is authorized.
The current [S2.2 review](21-Rebalance-Durability-Recovery-Review.md) links the
[plan API](19-Rebalance-Plan-API.md), [durable intent](20-Rebalance-Plan-Persistence.md),
and server-side version/ticket contracts. It defines restart and uncertain-result
recovery without blind replay; concrete API, wire and hosting-format changes
are approved, with S2 implementation pending. This does not approve Architecture Freeze.

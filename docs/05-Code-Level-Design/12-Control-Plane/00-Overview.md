# 05.12 hyperraft-control-plane

The module owns the pure [Placement Planner](02-Placement.md), the bounded
[Rebalance Executor](03-Rebalance.md), and the current
[Management MVP](04-Management-MVP.md). Management uses the existing Client
Admin boundary; its operation status and desired intent never replace Raft
actual state.

```text
io.hyperraft.control
├── placement
├── rebalance
├── security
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

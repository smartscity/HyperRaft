# Group Placement Flow

```mermaid
flowchart LR
    G[Sorted Group IDs assigned to one Cluster] --> P[Pure PlacementPlanner]
    T[Immutable Node inventory and current Placement views] --> P
    Y[3 Voter plus 2 Learner policy and constraints] --> P
    P --> D[PlacementPlan with desired targets and diagnostics]
    D --> F[Future Rebalance Planner]
    M[Actual GroupMembership] --> F
```

The [placement policy](../03-Configuration/04-Group-Placement.md) preserves
the complete-list sorted Group-to-Cluster assignment for future orchestration.
This phase plans Replica Nodes inside one assigned Cluster. It never overwrites
an existing Group's effective Membership, selects a Leader, writes a Raft log,
or executes migration. A failed Group constraint fails the entire call without
returning partial targets. A later Rebalance stage may compare desired targets
with actual Membership and derive safe migration actions.

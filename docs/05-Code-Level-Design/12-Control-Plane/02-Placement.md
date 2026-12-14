# Placement Planner

This document owns the current within-Cluster Replica selection algorithm.
The [Group Placement policy](../../03-Configuration/04-Group-Placement.md)
owns the external 3V+2L rule and the existing Group-to-Cluster assignment.
The [Placement domain model](../../02-Domain-Model/04-Placement.md) owns the
meaning of current, desired, and actual state.

## Objects and ownership

| Object | Responsibility |
|---|---|
| `PlacementInput` | Immutable Cluster inventory, ordered-independent Group requests, current Placement views, constraints, and fixed policy. |
| `PlacementNode` | Caller-supplied ClusterId, NodeId, operational observation, current Voter/Learner counts, and optional failure-domain label. Input rejects a Node assigned to another Cluster. |
| `PlacementConstraints` | Per-Group allowed/excluded Node hard filter. Empty allowed set means any ACTIVE Node. |
| `PlacementPlanner` | Stateless synchronous entry point; constructs one private planning session per call. |
| `ProjectedNodeLoads` | Session-local projected total, Voter, and Learner counts. It first subtracts requested Groups' current roles from inventory loads, preserving unrequested Group load. |
| `PlacementTopology` | Validated Node locations, per-Group policies and their content fingerprint. |
| `PlacementDomains` | Selects soft labels or strict zone eligibility once per Group. |
| `PlacementCandidateSelector` | Voter-first then Learner selection, with Group-local occupancy and ties. |
| `PlacementBalance` | Computes quotas and candidate ranking, updating projected loads after each assignment. |
| `PlacementDiagnosticsAccumulator` | Session-local movement and known-domain diversity accounting, separate from candidate selection. |
| `StablePlacementAffinity` | SHA-256 tie-break over UTF-8 GroupId, a zero separator, and UTF-8 NodeId; compare the unsigned first 64 bits, then lexical NodeId. |
| `GroupPlacementTarget` | Immutable exact 3V+2L, five distinct Node target without Leader. |
| `PlacementPlan` | Complete sorted target map and immutable target/projected distribution diagnostics. |

Only ACTIVE Nodes are candidates. The whole call fails with
`INSUFFICIENT_ELIGIBLE_NODES` when fewer than five are ACTIVE, or
`UNSATISFIABLE_PLACEMENT` when a Group's hard allowed/excluded filter leaves
fewer than five. Duplicate input identities or inconsistent current-load
counts fail validation. No partial plan escapes.

## Three-zone policy

Both the diagnostic and S2 paths provide the same immutable
[deployment inventory](../../03-Configuration/13-Topology-And-Protection.md).
For enrolled Groups, intersect allowed ACTIVE Nodes with the configured
region and zones for **both** roles. A Voter cannot occupy an already
selected zone. Five eligible Nodes in two zones therefore fail with
`INSUFFICIENT_VOTER_ZONES`, even if their optional labels differ.
Learners use distinct remaining Nodes and may share a Voter's zone.
Other Groups retain the existing soft ranking. Diagnostics count distinct
physical zones when available. The five-domain diversity counter can report
degradation for a valid three-zone target because it also counts Learners.

## Deterministic ranking and balance

Sort Groups by `GroupId.value()` and candidates by `NodeId.value()`.
For each Group select three distinct Voters, then two distinct Learners from
remaining candidates. A candidate's ranking tuple, smallest first, is:

1. proven unused failure domain before unknown or repeated domains;
2. whether the supplied current role count is below the role floor and the
   projected count has not yet reached that floor;
3. urgency to meet the role's floor-average quota within remaining Groups;
   Learner urgency reserves the Group opportunities still needed for a
   Node's Voter floor, so Voter-first selection cannot starve its Learner
   share late in the plan;
4. whether adding the role exceeds the role ceiling average;
5. whether adding any Replica exceeds the total ceiling average;
6. whether the same Node already holds this Group's same role;
7. current projected role count, then total count;
8. stable Group/Node affinity, then lexical NodeId.

Average floors and ceilings use eligible Node count and the current load of
unrequested Groups plus all requested 3V+2L slots. The current-underload
preference and floor urgency check prevent a greedy prefix from retaining so
many old roles that underloaded Nodes cannot reach their feasible share in
both roles. Ceilings are
soft balance preferences: explicit Group constraints and failure-domain
diversity may force skew. Existing healthy assignments remain preferred while
inside the envelope; adding a Node or draining one can change only the
assignments needed to improve balance. No weighted magic score is used.

After each assignment the session updates projected Voter/Learner/total
counts. This gives global balance across Group requests while keeping the
Planner stateless between calls. The output reports per-Node target and
projected loads; minimum, maximum, average, and skew for all three dimensions;
added/removed Node assignments; role changes; whether domain metadata was
available; and Groups whose known domain diversity is below three Voter or
five total domains. A zero degraded count without metadata is not a claim of
perfect failure-domain spread.

For G requested Groups and N eligible Nodes, candidate ranking scans at most
N Nodes for each of five slots: `O(G × N)` after input sorting. Group/Node
SHA-256 affinities are calculated once per candidate for each Group. The
session uses `O(G + N)` retained state plus its output targets. It owns no
thread, timer, disk, network, Raft state, or migration workflow.

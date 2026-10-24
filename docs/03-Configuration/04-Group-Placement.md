# Group Placement

## Ownership and inputs

The Control Plane computes desired `GroupId -> ClusterId -> Replica NodeIds` from the **complete configured GroupId set**, complete Cluster topology, and placement policy. The same complete GroupId set, topology, and policy produce the same desired placement. The pure `PlacementPlanner` now calculates Replica Nodes **within one assigned Cluster**; future `GroupManagement` will compose it with the existing Group-to-Cluster assignment below. No desired-placement snapshot is stored in Core or persisted by this policy. `HyperRaftDiscovery.registry()` supplies Cluster/Node topology and Node Endpoints, not desired or effective Group routing.

For Group-to-Cluster assignment, the ordinary `groups` list is the complete
logical Group set for the deployment, never a Node-local Replica list. The
within-Cluster `PlacementInput.groups` may be a reviewed subset; its Node load
counts include unrequested Groups so projected balance stays meaningful.
Complete Cluster topology comes from the Control Plane, a registry, or topology
configuration. A one-Cluster deployment can use its local Cluster and
configured Nodes. A multi-Cluster deployment needs the same complete topology
and policy for Group-to-Cluster assignment; a local Cluster ID alone is
insufficient.

## Initial assignment

For a new Group only, sort the **complete, distinct configured GroupId list** by `GroupId.value()` using Java `String.compareTo`. Sort the distinct Cluster IDs the same way by `ClusterId.value()`. If the Group's zero-based index in that sorted GroupId list is `rank`, select the Cluster at `Math.floorMod(rank, clusterCount)`. Reject an empty or duplicate GroupId list, an empty or duplicate Cluster topology, an unknown Node, duplicate Node identity across Clusters, or a Node assigned to a different Cluster. Every participant in authorized first creation must use the same complete GroupId list, topology, and policy. With 80 GroupIds and five Clusters, round-robin assignment gives exactly 16 Groups per Cluster. No randomness, local startup order, wall-clock input, or numeric parsing of String IDs participates.

For example, 25 physical Nodes can form five Clusters of five Nodes each (`PROD-HK-01` through `PROD-HK-05`). Eighty distinct configured String GroupIds produce 80 independent Raft Logs and elections, with 16 Groups assigned to each Cluster. Each Group has five local Replica instances inside its assigned Cluster, for 400 local StateMachine instances across the deployment. Each Cluster may have 16 different Group-local Leaders; it has no single Leader.

The calculation is desired state, not the actual placement of an existing Group. Adding or removing a GroupId from the complete set can shift the sorted ranks and therefore the **desired** Cluster for other Groups. A topology or policy change can do the same. Existing Groups retain their effective persisted `Membership` until an approved `MembershipChange` completes through Joint Consensus. The Control Plane validates desired NodeIds against authoritative topology; a Server recovers persisted Membership without trying to reconstruct a Cluster assignment from Registry or the current GroupId list. Missing or contradictory inputs block new Placement decisions, not recovery of an existing Group. This version adds no placement persistence format.

## Replica placement and Membership

The reviewed Placement Planner policy requires exactly **three VOTER and two LEARNER** target Replicas on five distinct ACTIVE Nodes in the assigned Cluster. At least five eligible Nodes are required; a Cluster may have more than five Nodes, but a Group selects only five. DRAINING and UNAVAILABLE Nodes cannot be in a new target. Per-Group allowed/excluded Node constraints are hard requirements; an unsatisfiable Group fails the complete calculation. No role count or anti-affinity constraint is relaxed to produce a partial plan. The earlier five-VOTER bootstrap sketch is superseded for desired-placement calculation by this phase.

Current load, valid existing placement, and optional caller-supplied failure-domain labels influence the target. Projected total, Voter, and Learner counts are updated after every selection. Voters receive first priority for known failure-domain diversity. The deterministic ranking, balance envelope, and SHA-256 tie-break are owned by [Placement code-level design](../05-Code-Level-Design/12-Control-Plane/02-Placement.md). No Leader is part of the target.

The Planner only returns `PlacementPlan`; it does not create a Group, Replica, or Raft configuration. A future authorized first-creation workflow must establish the chosen initial Membership durably before elections or writes. All five Nodes must use the same complete GroupId list, topology, policy, and creation decision. An existing Group always recovers its persisted Membership first; desired Placement cannot overwrite it. Absence of **local** files alone does not prove a Group is new: without explicit first-creation authorization, the Node catches up from an existing peer or remains unavailable. Missing, corrupt, or conflicting persisted state is never permission to bootstrap again.

Only Nodes selected by the effective Membership create a local Replica, Group storage directory, and StateMachine. A recovered local Replica that a new desired calculation omits is retained for reconciliation; it is never erased by a sorted-list assignment result.

## Safety boundary

A Group belongs to exactly one effective Cluster at a time. Every effective Member, Replica, quorum participant, heartbeat target, and elected Leader for that Group must be inside that Cluster. Each Group elects its own Leader; a Cluster has no global Leader. Voter eligibility and the current FOLLOWER/LEADER runtime role are separate facts; a Learner follows replication but never votes or campaigns. The [role contract](../02-Domain-Model/05-Replica-Roles-And-DR.md) explains the current model and proposed unified view.

`GroupMembership` remains actual Raft state; `GroupPlacementTarget` is desired state. The implemented `RebalancePlanner` compares one target with observed effective Membership and hosted replicas, and `RebalanceExecutor` requests one safe action at a time through the existing administration owners. Neither changes actual state merely by recalculating Placement. The Placement Planner itself does not call Membership Change, transfer leadership, create/destroy Replicas, or persist desired targets. Desired cross-Cluster movement remains future Control Plane work. Changing the sorted placement inputs alone cannot migrate a Group. No cross-Cluster Raft Group is supported; the migration protocol itself remains future work. Placement versioning, assignment persistence, reconciliation revisions, history, and atomic publication require a separate future decision if they become necessary.


## R3 multi-AZ and disaster-recovery proposal — IN_REVIEW, deferred

The [lifecycle revision](../05-Code-Level-Design/12-Control-Plane/07-Deferred-Lifecycle-Contracts.md)
preserves the Cluster boundary for each local Raft instance. Independent A/B
instances may represent the same business Group, with only one authorized
business writer and a separate committed-business replication stream.
Neither B's voters nor B's Leader joins A's Membership. Cluster is not an AZ:
Nodes in one logical Cluster may occupy different physical failure domains.
No cross-Cluster consensus or DR capability is implemented by this revision.

[Multi-AZ architecture](../01-System-Architecture/10-Multi-AZ-And-DR.md)
adds future per-Group protection within the same logical Cluster; it does not
remove Cluster validation. Physical Region/AZ/Host diversity becomes a hard,
versioned constraint only in that future phase, including every intermediate
membership configuration. Current optional failure-domain ranking is not a
hard survival guarantee. Five-Voter 2+2+1 and four-Voter 2+2 are future options,
not supported by the current exact 3V+2L target. Asynchronous remote backups
cannot satisfy a selected Region-loss RPO=0 contract.

## Retained earlier design text

The material below is retained for traceability. Current implementation facts
above take precedence; retaining a sketch does not approve or implement it,
and this alignment does not declare Architecture Freeze.

<details>
<summary>Earlier design text (historical; its ReplicaRole.LEARNER sketch is superseded above)</summary>

# Group Placement

## Ownership and inputs

The Control Plane computes desired `GroupId -> ClusterId -> Replica NodeIds` from the **complete configured GroupId set**, complete Cluster topology, and placement policy. The same complete GroupId set, topology, and policy produce the same desired placement. The pure `PlacementPlanner` now calculates Replica Nodes **within one assigned Cluster**; future `GroupManagement` will compose it with the existing Group-to-Cluster assignment below. No desired-placement snapshot is stored in Core or persisted by this policy. `HyperRaftDiscovery.registry()` supplies Cluster/Node topology and Node Endpoints, not desired or effective Group routing.

For Group-to-Cluster assignment, the ordinary `groups` list is the complete
logical Group set for the deployment, never a Node-local Replica list. The
within-Cluster `PlacementInput.groups` may be a reviewed subset; its Node load
counts include unrequested Groups so projected balance stays meaningful.
Complete Cluster topology comes from the Control Plane, a registry, or topology
configuration. A one-Cluster deployment can use its local Cluster and
configured Nodes. A multi-Cluster deployment needs the same complete topology
and policy for Group-to-Cluster assignment; a local Cluster ID alone is
insufficient.

## Initial assignment

For a new Group only, sort the **complete, distinct configured GroupId list** by `GroupId.value()` using Java `String.compareTo`. Sort the distinct Cluster IDs the same way by `ClusterId.value()`. If the Group's zero-based index in that sorted GroupId list is `rank`, select the Cluster at `Math.floorMod(rank, clusterCount)`. Reject an empty or duplicate GroupId list, an empty or duplicate Cluster topology, an unknown Node, duplicate Node identity across Clusters, or a Node assigned to a different Cluster. Every participant in authorized first creation must use the same complete GroupId list, topology, and policy. With 80 GroupIds and five Clusters, round-robin assignment gives exactly 16 Groups per Cluster. No randomness, local startup order, wall-clock input, or numeric parsing of String IDs participates.

For example, 25 physical Nodes can form five Clusters of five Nodes each (`PROD-HK-01` through `PROD-HK-05`). Eighty distinct configured String GroupIds produce 80 independent Raft Logs and elections, with 16 Groups assigned to each Cluster. Each Group has five local Replica instances inside its assigned Cluster, for 400 local StateMachine instances across the deployment. Each Cluster may have 16 different Group-local Leaders; it has no single Leader.

The calculation is desired state, not the actual placement of an existing Group. Adding or removing a GroupId from the complete set can shift the sorted ranks and therefore the **desired** Cluster for other Groups. A topology or policy change can do the same. Existing Groups retain their effective persisted `Membership` until an approved `MembershipChange` completes through Joint Consensus. The Control Plane validates desired NodeIds against authoritative topology; a Server recovers persisted Membership without trying to reconstruct a Cluster assignment from Registry or the current GroupId list. Missing or contradictory inputs block new Placement decisions, not recovery of an existing Group. This version adds no placement persistence format.

## Replica placement and Membership

The reviewed Placement Planner policy requires exactly **three VOTER and two LEARNER** target Replicas on five distinct ACTIVE Nodes in the assigned Cluster. At least five eligible Nodes are required; a Cluster may have more than five Nodes, but a Group selects only five. DRAINING and UNAVAILABLE Nodes cannot be in a new target. Per-Group allowed/excluded Node constraints are hard requirements; an unsatisfiable Group fails the complete calculation. No role count or anti-affinity constraint is relaxed to produce a partial plan. The earlier five-VOTER bootstrap sketch is superseded for desired-placement calculation by this phase.

Current load, valid existing placement, and optional caller-supplied failure-domain labels influence the target. Projected total, Voter, and Learner counts are updated after every selection. Voters receive first priority for known failure-domain diversity. The deterministic ranking, balance envelope, and SHA-256 tie-break are owned by [Placement code-level design](../05-Code-Level-Design/12-Control-Plane/02-Placement.md). No Leader is part of the target.

The Planner only returns `PlacementPlan`; it does not create a Group, Replica, or Raft configuration. A future authorized first-creation workflow must establish the chosen initial Membership durably before elections or writes. All five Nodes must use the same complete GroupId list, topology, policy, and creation decision. An existing Group always recovers its persisted Membership first; desired Placement cannot overwrite it. Absence of **local** files alone does not prove a Group is new: without explicit first-creation authorization, the Node catches up from an existing peer or remains unavailable. Missing, corrupt, or conflicting persisted state is never permission to bootstrap again.

Only Nodes selected by the effective Membership create a local Replica, Group storage directory, and StateMachine. A recovered local Replica that a new desired calculation omits is retained for reconciliation; it is never erased by a sorted-list assignment result.

## Safety boundary

A Group belongs to exactly one effective Cluster at a time. Every effective Member, Replica, quorum participant, heartbeat target, and elected Leader for that Group must be inside that Cluster. Each Group elects its own Leader; a Cluster has no global Leader. `MembershipRole.VOTER` may run as a `ReplicaRole.FOLLOWER` or `ReplicaRole.LEADER`; `MembershipRole.LEARNER` runs as `ReplicaRole.LEARNER` and never votes.

`GroupMembership` remains actual Raft state; `GroupPlacementTarget` is desired state. A later Rebalance Planner will compare them and produce reviewed migration steps. This phase does not call Membership Change, transfer leadership, create/destroy Replicas, or persist desired targets. Desired cross-Cluster movement remains future Control Plane work. Changing the sorted placement inputs alone cannot migrate a Group. No cross-Cluster Raft Group is supported in this phase; the migration protocol itself remains future work. Placement versioning, assignment persistence, reconciliation revisions, history, and atomic publication require a separate future decision if they become necessary.

</details>

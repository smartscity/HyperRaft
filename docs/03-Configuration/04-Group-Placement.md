# Group Placement

## Ownership and inputs

`GroupManagement` in the Control Plane owns the desired `GroupId -> ClusterId` assignment. It publishes an immutable, versioned [PlacementSnapshot](../05-Code-Level-Design/02-Core/10-Placement.md) containing the configured logical GroupIds, Cluster-to-Node topology, and assigned Cluster for each Group. Server and Client consume that value without depending on the Control Plane module. `NodeDiscovery` continues to resolve only `NodeId -> Node -> Endpoint`.

The ordinary `groups` list is the complete logical Group set for the deployment, never a Node-local Replica list. Cluster topology is authoritative input from the Control Plane, a registry, or topology configuration. A one-Cluster local deployment may assemble the snapshot from its local Cluster and configured Nodes. A multi-Cluster deployment must obtain a common snapshot; a local Cluster ID alone is insufficient to calculate global placement.

## Initial assignment

For a new Group only, sort distinct Cluster IDs lexicographically by their stable `ClusterId.value()` strings and select index `Math.floorMod(groupId.value(), clusterCount)`. Reject empty or duplicate topology, an unknown Node, duplicate Node identity across Clusters, a missing Group assignment, or a Node assigned to a different Cluster. The ordered Cluster list and GroupId are stable inputs: 80 consecutive GroupIds across five Clusters assign 16 Groups to each. No randomness, local startup order, or wall-clock input participates.

For example, 25 physical Nodes can form five Clusters of five Nodes each (`PROD-HK-01` through `PROD-HK-05`). Eighty consecutive configured GroupIds produce 80 independent Raft Logs and elections, with 16 Groups assigned to each Cluster. Each Group has five local Replica instances inside its assigned Cluster, for 400 local StateMachine instances across the deployment. Each Cluster may have 16 different Group-local Leaders; it has no single Leader.

`GroupManagement` durably records the resulting assignment in its authoritative placement source and publishes it in the snapshot. Existing Group assignments are never recalculated when topology changes. A new topology version can affect initial placement of **new** Groups; changing an existing assignment requires an explicit migration. At startup, a Server compares recovered Membership NodeIds with the assigned Cluster topology and rejects a conflict rather than silently moving or deleting a Replica. The local Raft storage does not acquire a new placement metadata format in this version.

## Replica placement and Membership

First-version policy requires exactly five distinct Nodes per Cluster and **five VOTER Replicas**: all five Cluster Nodes host the Group and participate in quorum. A Cluster with another Node count is rejected by this version's policy. This policy is common to the Cluster, never a per-Group user setting. A future three-VOTER/two-LEARNER policy requires its own reviewed change. Replica placement uses the five Nodes in the assigned Cluster directly.

For a brand-new Group, construct `Set<Member>` from those Cluster Nodes in stable NodeId order with `MembershipRole.VOTER`, then create `Membership.stable(...)` at the agreed initial configuration position and persist it before accepting elections or writes. All five Nodes must derive the same initial configuration from the same published Placement snapshot. An existing Group always recovers its persisted Membership first; Placement cannot overwrite it. Absence of **local** files alone does not prove a Group is new: `GroupManagement` must authorize first creation from its durable group registry; otherwise the Node catches up from an existing Cluster peer or remains unavailable. Missing, corrupt, or conflicting persisted state is never permission to bootstrap again.

Only Nodes selected by the effective Membership create a local Replica, Group storage directory, and StateMachine. A recovered local Replica that a new desired snapshot omits is retained out of service for reconciliation; it is never erased by a hash result.

## Safety boundary

A Group belongs to exactly one Cluster at a time. Every effective Member, Replica, quorum participant, heartbeat target, and elected Leader for that Group must be inside its assigned Cluster. Each Group elects its own Leader; a Cluster has no global Leader. `MembershipRole.VOTER` may run as a `ReplicaRole.FOLLOWER` or `ReplicaRole.LEADER`; `MembershipRole.LEARNER` runs as `ReplicaRole.LEARNER` and never votes.

Desired cross-Cluster movement is Control Plane work: plan the move, catch up new Replicas, use `MembershipChange` and Joint Consensus, remove old Replicas, and only then publish the new assignment. Changing the hash input or the snapshot alone cannot migrate a Group. No cross-Cluster Raft Group is supported in the first version; the migration protocol itself remains future work.

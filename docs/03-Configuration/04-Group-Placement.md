# Group Placement

## Ownership and inputs

`GroupManagement` in the Control Plane computes desired `GroupId -> ClusterId -> Replica NodeIds` from the configured GroupIds, complete Cluster topology, and placement policy. The same GroupId, topology, and policy produce the same desired placement. No desired-placement snapshot is stored in Core or persisted by this first-version policy. `HyperRaftDiscovery.registry()` supplies Cluster/Node topology and Node Endpoints, not desired or effective Group routing.

The ordinary `groups` list is the complete logical Group set for the deployment, never a Node-local Replica list. Complete Cluster topology comes from the Control Plane, a registry, or topology configuration. A one-Cluster deployment can use its local Cluster and configured Nodes. A multi-Cluster deployment needs the same complete topology and policy for each desired-placement calculation; a local Cluster ID alone is insufficient.

## Initial assignment

For a new Group only, sort distinct Cluster IDs lexicographically by their stable `ClusterId.value()` strings and select index `Math.floorMod(groupId.value(), clusterCount)`. Reject empty or duplicate topology, an unknown Node, duplicate Node identity across Clusters, or a Node assigned to a different Cluster. The ordered Cluster list and GroupId are stable inputs: 80 consecutive GroupIds across five Clusters assign 16 Groups to each. No randomness, local startup order, or wall-clock input participates.

For example, 25 physical Nodes can form five Clusters of five Nodes each (`PROD-HK-01` through `PROD-HK-05`). Eighty consecutive configured GroupIds produce 80 independent Raft Logs and elections, with 16 Groups assigned to each Cluster. Each Group has five local Replica instances inside its assigned Cluster, for 400 local StateMachine instances across the deployment. Each Cluster may have 16 different Group-local Leaders; it has no single Leader.

The calculation is desired state, not the actual placement of an existing Group. When topology or policy changes, `GroupManagement` may calculate a different desired result, but the Group retains its effective persisted `Membership` until an approved `MembershipChange` completes through Joint Consensus. The Control Plane validates desired NodeIds against authoritative topology; a Server recovers persisted Membership without trying to reconstruct a Cluster assignment from Registry. Missing or contradictory topology blocks new Placement decisions, not recovery by hash. This version adds no placement persistence format.

## Replica placement and Membership

First-version policy requires exactly five distinct Nodes per Cluster and **five VOTER Replicas**: all five Cluster Nodes host the Group and participate in quorum. A Cluster with another Node count is rejected by this version's policy. This policy is common to the Cluster, never a per-Group user setting. A future three-VOTER/two-LEARNER policy requires its own reviewed change. Replica placement uses the five Nodes in the assigned Cluster directly.

For an explicitly authorized brand-new Group, construct `Set<Member>` from the selected Cluster Nodes in stable NodeId order with `MembershipRole.VOTER`, then create `Membership.stable(...)` at the agreed initial configuration position and persist it before accepting elections or writes. All five Nodes must use the same GroupId, topology, policy, and creation decision. An existing Group always recovers its persisted Membership first; desired Placement cannot overwrite it. Absence of **local** files alone does not prove a Group is new: without explicit first-creation authorization, the Node catches up from an existing peer or remains unavailable. Missing, corrupt, or conflicting persisted state is never permission to bootstrap again.

Only Nodes selected by the effective Membership create a local Replica, Group storage directory, and StateMachine. A recovered local Replica that a new desired calculation omits is retained for reconciliation; it is never erased by a hash result.

## Safety boundary

A Group belongs to exactly one effective Cluster at a time. Every effective Member, Replica, quorum participant, heartbeat target, and elected Leader for that Group must be inside that Cluster. Each Group elects its own Leader; a Cluster has no global Leader. `MembershipRole.VOTER` may run as a `ReplicaRole.FOLLOWER` or `ReplicaRole.LEADER`; `MembershipRole.LEARNER` runs as `ReplicaRole.LEARNER` and never votes.

Reconciliation compares desired Placement with effective `Membership`, requests `MembershipChange`, and applies Joint Consensus before actual membership changes. Desired cross-Cluster movement remains future Control Plane work: plan the move, catch up new Replicas, transition Membership safely, and remove old Replicas. Changing the hash input alone cannot migrate a Group. No cross-Cluster Raft Group is supported in the first version; the migration protocol itself remains future work. Placement versioning, assignment persistence, reconciliation revisions, history, and atomic publication require a separate future decision if they become necessary.

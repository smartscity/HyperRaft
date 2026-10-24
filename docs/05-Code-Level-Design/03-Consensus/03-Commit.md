# Commit

## Purpose and ownership

Consensus `Quorum.reached(GroupMembership, Set<NodeId>)` delegates to the Core
[effective membership rule](../02-Core/03-Membership.md). It is a static policy
boundary with no mutable membership state or alternate majority calculation.
`LeaderReplication` owns replicated progress and current-term commit decisions.

## Usage and invariants

Stable counts only voters. Joint requires both previous and next majorities;
union-majority counting is invalid. Learners can acknowledge replication but
cannot raise the voter majority threshold or supply votes. Commit advancement
still requires a current-term entry and the existing persistence boundary.

The old CommitPolicy/CommitDecision/ReplicationMatch interface sketch is
**Deprecated** and removed. Current implementation and ordering are described in
[Replication](../../04-Module-Architecture/04-Replication.md) and the
[durability flow](../../06-Core-Flows/06-Log-Replication-And-Durability-Flow.md).

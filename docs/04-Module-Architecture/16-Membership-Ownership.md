# Membership module ownership

This document owns module boundaries for implemented Learner and Dynamic
Membership. It supersedes older package sketches for membership in Core,
Consensus, and Runtime.

| Module | Owned responsibility |
|---|---|
| Core | `GroupMembership`, `MembershipConfiguration`, `StableMembership`, `JointMembership`, and `GroupMembershipConfig`; immutable voter, learner, and quorum rules. The same model is used for Stable bootstrap input; there is no parallel bootstrap identity model. |
| Storage | Versioned configuration log and Snapshot metadata encoding, integrity checks, and durable publication. |
| Consensus | Election and commit decisions that consume Core's effective membership; no separate membership state or transition package. |
| Replication | Bounded per-peer progress for effective voters and learners; commit decisions use Core's quorum rule. |
| Runtime | `MembershipLog` reconstructs effective membership and validates Snapshot/configuration evidence before publication or compaction; `MembershipChangeOperation` owns one transient Leader transition; Replica flows apply the rule to election, replication, ReadIndex, and Snapshot installation. |
| Server | Preprovisioned Group bootstrap and the bounded Leader-owned administration facade. |
| Discovery and Transport | Endpoint lookup and bounded delivery; neither decides voter eligibility or quorum. |

Server and Replica own actual Membership transitions. The implemented
`AdminCommand.ChangeMembership` travels through the bounded `ControlClient`
and Server Admin RPC; `GroupControl` and `RebalanceExecutor` request changes
through that boundary and reobserve actual state. They do not execute Joint
Consensus themselves. No dedicated membership worker or pool is created per
Group.

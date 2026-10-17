# Membership module ownership

This document owns module boundaries for implemented Learner and Dynamic
Membership. It supersedes older package sketches for membership in Core,
Consensus, and Runtime.

| Module | Owned responsibility |
|---|---|
| Core | `GroupMembership`, `MembershipConfiguration`, `StableMembership`, `JointMembership`, and `GroupMembershipConfig`; immutable voter, learner, and quorum rules. Legacy `Membership` is a bootstrap input only. |
| Storage | Versioned configuration log and Snapshot metadata encoding, integrity checks, and durable publication. |
| Consensus | Election and commit decisions that consume Core's effective membership; no separate membership state or transition package. |
| Replication | Bounded per-peer progress for effective voters and learners; commit decisions use Core's quorum rule. |
| Runtime | `MembershipLog` reconstructs effective membership from Snapshot and log; `MembershipChangeOperation` owns one transient Leader transition; Replica flows apply the rule to election, replication, ReadIndex, and Snapshot installation. |
| Server | Preprovisioned Group bootstrap and the bounded Leader-owned administration facade. |
| Discovery and Transport | Endpoint lookup and bounded delivery; neither decides voter eligibility or quorum. |

Server and Replica own actual Membership transitions. The implemented
`AdminCommand.ChangeMembership` travels through the bounded `ControlClient`
and Server Admin RPC; `GroupControl` and `RebalanceExecutor` request changes
through that boundary and reobserve actual state. They do not execute Joint
Consensus themselves. No dedicated membership worker or pool is created per
Group.


## Retained earlier design text

The material below is retained for traceability. Current implementation facts
above take precedence; retaining a sketch does not approve or implement it,
and this alignment does not declare Architecture Freeze.

<details>
<summary>Earlier design text (preserved verbatim)</summary>

# Membership MVP module ownership

This document owns the module boundaries for the current Learner and Dynamic
Membership phase. Its current-phase ownership supersedes earlier package
sketches for membership in the Core, Consensus, and Runtime module pages.

| Module | Owned responsibility |
|---|---|
| Core | `GroupMembership`, `MembershipConfiguration`, `StableMembership`, `JointMembership`, and `GroupMembershipConfig`; immutable voter, learner, and quorum rules. Legacy `Membership` is a bootstrap input only. |
| Storage | Versioned configuration log and Snapshot metadata encoding, integrity checks, and durable publication. |
| Consensus | Election and commit decisions that consume Core's effective membership; no separate membership state or transition package. |
| Replication | Bounded per-peer progress for effective voters and learners; commit decisions use Core's quorum rule. |
| Runtime | `MembershipLog` reconstructs effective membership from Snapshot and log; `MembershipChangeOperation` owns one transient Leader transition; Replica flows apply the rule to election, replication, ReadIndex, and Snapshot installation. |
| Server | Preprovisioned Group bootstrap and the bounded Leader-owned administration facade. |
| Discovery and Transport | Endpoint lookup and bounded delivery; neither decides voter eligibility or quorum. |

The current phase exposes administration through Server and Replica APIs.
Client-facing `MembershipChange` command envelopes and Control Plane workflows
in earlier design sketches remain future work; they are not required to
reconstruct or change effective Raft membership in this phase. No dedicated
membership worker or pool is created per Group.

</details>

# GroupMembership

**Purpose and usage.** Immutable, Group-local view of the **currently effective membership rule and the Raft log position that established it**; consumed by election, ReadIndex quorum verification, replication commit and Control Plane membership reconciliation. **Module:** `hyperraft-core`. See `../../flows/05-Election-Flow.md`, `../../control-plane/05-Membership-Leadership.md` and `../../09-Raft-Protocol.md`.

| Field | Type | Required | Description |
|---|---|---|---|
| `configuration` | `MembershipConfiguration` | Yes | Exactly one effective stable or joint configuration |
| `configurationLogIndex` | `long` | Yes | Raft index of configuration entry represented by this view; not an independent version counter |

`MembershipConfiguration` is a sealed immutable value with **exactly one** case:

| Case | Fields | Meaning |
|---|---|---|
| `StableMembership` | `members: GroupMembershipConfig` | Single stable voter/learner configuration |
| `JointMembership` | `previous: GroupMembershipConfig`, `next: GroupMembershipConfig` | Joint voter quorums; old and new each require their own majority |

`GroupMembershipConfig` is independently defined in `15-GroupMembershipConfig.md`. Voters/learners are disjoint; learners do not vote. `configuration` and `configurationLogIndex` are restored/updated atomically **as a state view**.

**Protocol caveat:** a snapshot of committed membership alone is *not* the entire membership-change state machine. Uncommitted configuration entries and any protocol-defined effective in-flight transition are tracked separately in ConsensusEngine and reconstructed from the log. Define their activation/commit behavior in `../../09-Raft-Protocol.md` (joint quorum must activate at the protocol's prescribed point); do not infer that joint voting always begins only after the joint entry is committed. A configuration-log position is used to detect stale Control Plane operations only after authoritative reconciliation.

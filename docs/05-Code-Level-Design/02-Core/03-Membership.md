# Membership

This document owns the effective Raft membership schema. `GroupMembership`
contains exactly one `MembershipConfiguration` and the log index that installed
it. `MembershipConfiguration` is either `StableMembership` with one
`GroupMembershipConfig`, or `JointMembership` with `previous` and `next`
configurations. A config contains disjoint voter and learner `NodeId` sets and
at least one voter. There is no second runtime membership truth.

```text
GroupMembership(configuration, configurationLogIndex)
  MembershipConfiguration
    StableMembership(members: GroupMembershipConfig)
    JointMembership(previous: GroupMembershipConfig,
                    next: GroupMembershipConfig)
  GroupMembershipConfig(voters, learners)
```

Stable quorum is a strict majority of `members.voters`. Joint quorum requires
strict majorities of both `previous.voters` and `next.voters`; a union majority
is insufficient. Learners receive replication and Snapshot installation but
never vote, campaign, lead, or count for commit or ReadIndex. Joint election
participants are voters in either side, with both majorities required to elect.

`configurationLogIndex` identifies the latest effective configuration entry,
or zero for bootstrap. A configuration entry becomes effective when durably
appended to the local Raft log, regardless of commitment. Truncating the suffix
recomputes the effective configuration from the Snapshot boundary and retained
entries. The Snapshot carries the configuration effective at its included index.

`MembershipChange` represents a requested administrative operation. Its
transient progress is separate from `GroupMembership`, and recovery requires
only the Snapshot and Raft log. This entry type is internal Raft data, never a
business `Command` passed to the StateMachine.

The older `Membership`/`Member` value remains a bootstrap configuration input
for existing Server constructors. It converts once to `GroupMembership`; no
election, replication, commit, or ReadIndex decision reads it after recovery.

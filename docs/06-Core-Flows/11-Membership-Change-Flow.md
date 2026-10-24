# Membership Change Flow

`MembershipChangeFlow` runs on the Group's existing Replica dispatcher. It
accepts one bounded Leader-owned operation at a time. The operation records
transient progress; `MembershipLog` reconstructs the effective
`GroupMembership` from a verified Snapshot and durable configuration entries.

`GroupMembershipConfig.voters` and `.learners` define membership qualification. A change never makes a Learner
eligible for an election until the effective configuration promotes it to
Voter. Members stay inside the Group's assigned Cluster; cross-Cluster
migration needs a separately reviewed Control Plane protocol.

## Voter change

```mermaid
sequenceDiagram
    participant Admin
    participant L as Leader membership operation
    participant Log as Durable Raft log
    participant R as Existing replication
    Admin->>L: addVoter or promoteLearner
    L->>Log: append Learner config if needed
    L->>R: replicate to Learner
    R-->>L: matchIndex >= fixed catch-up barrier
    L->>Log: append Joint(previous, next)
    Note over L,Log: Joint is effective on durable append
    R-->>L: old and new voter majorities commit Joint
    L->>Log: append Stable(next)
    Note over L,Log: Stable is effective on durable append
    R-->>L: next voter majority commits Stable
    L-->>Admin: completed effective membership
```

`removeVoter` follows the same Joint then Stable sequence without a catch-up
stage. A removed Leader steps down after the final entry commits. A Learner-only
change uses one Stable entry because its voter quorum does not change.

`replaceVoter(source, target, retainSourceAsLearner)` stages an absent target
as Learner, waits for its fixed Leader replication barrier, and changes exactly
one Voter in one Joint then Stable transition. If the source is the local
Leader, the request rejects with `LEADERSHIP_TRANSFER_REQUIRED`; a caller must
transfer leadership and reobserve before retrying. Retaining source as Learner
supports role-only swaps without re-creating its Replica.

## Recovery and failure

Configuration entries take effect on durable append, including uncommitted
entries. A suffix replacement recomputes membership before acknowledging the
Leader. Election, commit, and ReadIndex use that effective configuration.
Snapshot capture stores the configuration at the included applied index before
log compaction; InstallSnapshot restores it before normal protocol resumes.

After failover, a new Leader with an effective Joint entry commits a
current-term entry under Joint quorum, then appends the final Stable entry.
Even an already committed inherited Joint waits for this current-term barrier;
a persisted but uncommitted NO_OP does not satisfy it.
The old Leader's operation object is never needed for recovery. Requests that
time out have an ambiguous outcome; `queryMembership` reports the authoritative
effective rule for reconciliation.

`membershipView` exposes that rule together with the local Leader's transient
operation phase, target, required configuration index or fixed catch-up
barrier, and target replication match index. The operation view may change or
disappear after leadership changes; only its `GroupMembership` is authoritative.

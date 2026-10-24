# Leadership

## Purpose and ownership

`ReplicaRole` contains exactly FOLLOWER, CANDIDATE and LEADER. `ReplicaElection`
is the single election state owner. It keeps durable term/vote and an optional
`ElectionRound`; the public `role()` projects CANDIDATE from that round's durable
formal self-vote. No second candidate flag, persistent enum, worker or state machine
is introduced. Role ordinal values are not a wire or storage format.

## Usage and lifecycle

PreVote does not change the durable term and remains FOLLOWER. Formal election stages
a new term and self-vote; before successful persistence its public role remains
FOLLOWER. `ElectionFlow` publishes CANDIDATE after persistence, before sending formal
requests. `ReplicaElection.becomeLeader()` itself requires the durable self-vote and
a current effective quorum, including a single-voter Group. Flow callback ordering
is an additional guard, not a substitute for this owner invariant. Same-term leader contact,
higher-term step-down, restart or a new PreVote round clears candidacy. Timed-out
candidates may retry through the existing election deadline; no new timer is added.

Membership eligibility is read from [Core Membership](../02-Core/03-Membership.md).
A Voter may follow, campaign or lead. A Learner remains FOLLOWER internally and cannot
vote, campaign, lead or count toward quorum. Joint elections require both majorities.
Lifecycle and synchronization phase do not belong in `ReplicaRole`.

```mermaid
stateDiagram-v2
    [*] --> FOLLOWER
    FOLLOWER --> CANDIDATE: formal vote durable
    CANDIDATE --> LEADER: durable vote and quorum
    CANDIDATE --> FOLLOWER: round cancelled
    LEADER --> FOLLOWER: step-down
```

## Related flows and public projection

[Election flow](../../06-Core-Flows/04-Election-Flow.md) owns ordering.
[Control state API](../12-Control-Plane/16-Replica-State-API.md) combines membership
eligibility and this role into LEARNER/FOLLOWER/CANDIDATE/LEADER/UNKNOWN. Its existing
wire fields and “选举中” label are preserved; no new Admin role value is needed.

## Leadership transfer

The current one-attempt, ticket-bound protocol remains owned by
[transfer operations](../12-Control-Plane/17-Leadership-Transfer-Operations.md) and
[Runtime recovery](../08-Runtime/07-Leadership-Transfer-Recovery.md). The target must
be a qualified retained Voter, and a transfer still uses the normal durable formal
election and quorum. The model cleanup does not relax incarnation/term fences,
change retry semantics or grant new recovery/deployment authority.

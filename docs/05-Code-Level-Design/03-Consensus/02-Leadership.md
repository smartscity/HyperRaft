# Leadership

## Current implementation

`ReplicaRole` currently contains FOLLOWER and LEADER only. PreVote and formal
candidacy belong to ElectionRound/VotePhase; the low-level role remains
FOLLOWER while an election is in progress. There is no implemented
ReplicaRole.LEARNER, LeadershipState record or LeadershipDecision enum.
The previous code sketch was not an implemented API.

Membership eligibility is a separate configuration fact. A Voter may follow,
campaign or lead. A Learner uses the following replication path but cannot
vote, campaign, lead or count toward quorum. Election reads the effective
GroupMembership on every decision; a role label cannot override membership.

## R2 unified role view — proposed, IN_REVIEW

The [domain role contract](../../02-Domain-Model/05-Replica-Roles-And-DR.md)
owns a derived LEARNER/FOLLOWER/CANDIDATE/LEADER view and the legal combination
table. It does not introduce a second persisted role or change quorum rules.
Synchronization phase and cross-Cluster ACTIVE/STANDBY are separately named.
No Java enum or diagnostic API changes are implemented by this revision.

## Leadership Transfer

The Leader's `LeadershipTransferFlow` accepts one bounded transfer to a
retained Voter under a committed Stable configuration. It waits until the
existing replication progress for that target reaches the Leader's fixed log
barrier, then sends `TimeoutNow(term, barrierIndex)` over the peer transport.
The target accepts it only from its observed Leader at the same term, while it
is a Voter under committed Stable Membership and its local log reaches the
barrier. `ElectionFlow` persists the higher term and self-vote before sending
formal Vote requests. Quorum and election remain with existing Raft owners.

The transfer future completes only after the former Leader observes the
target as actual Leader. A failed send, timeout, different elected Leader, or
shutdown fails the transient request without changing Membership. Callers
reconcile an ambiguous result by reading current leadership. This mechanism
does not choose or pin a permanent Leader for Placement.

## R3-S1.2 recovery proposal — not implemented

The user confirmed displaying CANDIDATE as “选举中”. The read projection is
specified in [Control state API](../12-Control-Plane/16-Replica-State-API.md).
[Runtime transfer recovery](../08-Runtime/07-Leadership-Transfer-Recovery.md)
proposes incarnation-bound tickets, source/target retirement, quorum-confirmed
higher-term fencing, and an explicitly requested normal election when an
unreachable old target prevents same-term retirement. None changes who may vote
or the quorum rule; the latter recovery action and its availability impact
remain under review. Current TimeoutNow and transient transfer APIs do not yet
provide these guarantees.

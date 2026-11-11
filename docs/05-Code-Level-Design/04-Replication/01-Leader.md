# Leader replication

`LeaderReplication` owns Group-local follower progress and commit eligibility.
`ReplicationProgressTracker` retains the effective configuration's peers,
including Learners for catch-up. Runtime's `LeaderReplicationSession` owns one
bounded correlated request window per peer (default one); `ReplicationResponseHandler` handles a
higher term before interpreting ACKs. Stale request IDs and wrong terms do
not advance progress. An ACK cannot advance beyond the entries actually sent.

`committableIndex(currentTerm, committedIndex)` finds the highest index with
the current configuration's quorum using binary search over monotonic match
positions. Stable membership requires its voter majority; Joint membership
requires both old and new majorities. Learners never count. The candidate
advances commit only if its log term equals `currentTerm`; older entries commit
indirectly. Indexed log terms are nondecreasing. Search is logarithmic in the
uncommitted index range and does not read payloads or perform disk I/O.

Runtime performs bounded cold batch reads through the shared storage executor,
constructs Replication on the Replica owner, and persists a newly eligible
commit before notifying Apply. This changes no quorum, durability or successful
client write semantics. Core owns the protocol values; transport endpoints
remain outside the Replication module.


## Accepted-prefix transmission and durable qualification

Runtime's AcceptedLeaderLog supplies a bounded immutable contiguous prefix for
sending before local append durability. The public durable LogStorage view is
unchanged. Every reply still matches the current term, RPC identity and actual
sent-through limit before it can release flights or affect a peer claim.

A successful remote ACK releases its bounded request window even while local I/O
is outstanding. PendingDurableAcknowledgements accumulates the highest validated
prefix per peer and supplies a send cursor independently from consensus matches.
Only `min(remote acknowledged prefix, local durable lastIndex)` can be promoted
into LeaderReplication progress; the existing quorum/current-term decision and
durable commit before Apply remain authoritative. Conflicts, snapshot transitions,
peer removal and epoch loss invalidate the corresponding claims and flights.

The owner coalesces commit/send intentions over bounded completion and ACK batches.
It checks the eligible commit before admitting additional append batches, while
actual storage operations remain ordered and only one commit receipt is pending.
See [implementation-only revision](../../engineering/Write-Pipeline-Replica-2026-11-11.md);
all validation of this revision is NOT RUN.

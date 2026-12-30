# Leader replication

`LeaderReplication` owns Group-local follower progress and commit eligibility.
`ReplicationProgressTracker` retains the effective configuration's peers,
including Learners for catch-up. Runtime's `LeaderReplicationSession` owns one
bounded correlated request window per peer (default one); `ReplicationResponseHandler` handles a
higher term before interpreting ACKs. Stale request IDs and wrong terms do
not advance progress. An ACK cannot advance beyond the entries actually sent.

`committableIndex(currentTerm, committedIndex)` finds the highest index with
the current configuration's quorum. The dispatcher probes the local durable
tail first. On a miss the greatest strictly smaller peer match bounds the
remaining binary search. No peer changes its vote in the skipped interval.
Each probe uses the effective membership. Search scratch is local to this
call and cannot cross a configuration change or a restart.
Stable membership requires its voter majority. Joint membership
requires both old and new majorities. Learners never count. The candidate
advances commit only if its log term equals `currentTerm`; older entries commit
indirectly. Indexed log terms are nondecreasing. Search is logarithmic in the
uncommitted index range and does not read payloads or perform disk I/O.

Runtime performs bounded cold batch reads through the shared storage executor,
constructs Replication on the Replica owner, and persists a newly eligible
commit before notifying Apply. This changes no quorum, durability or successful
client write semantics. Core owns the protocol values; transport endpoints
remain outside the Replication module.

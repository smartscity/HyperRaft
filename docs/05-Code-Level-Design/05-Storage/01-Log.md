# Log Storage

`LogStorage` is the stable Group-local, synchronous Raft log port. Current
methods include single and list `append`, `entry`, `entries`, `term`,
`lastIndex`, `lastTerm`, `commitIndex`, `commit`, `truncateSuffix`,
`replaceSuffix`, `compactPrefix`, and `installSnapshot`, together with the
retained boundary accessors. The implementation does not expose segment files,
channels, or byte buffers to Consensus, Replication, or Runtime.

`append(List<LogEntry>)` forces the new records and publishes the durable last
index before returning. It can advance `lastIndex` without advancing
`commitIndex`. `commit` only publishes a higher durable commit boundary after
the Raft quorum or follower leader-commit rule. Recovery replays only through
the persisted commit index. Page-cache write alone never authorizes a follower
ACK or leader local durability completion. Runtime submits blocking mutations
and cold replication reads to its shared storage executor; the Replica owner
receives completions and sends protocol responses.

`NO_OP` and `CONFIGURATION` remain ordinary durable log records with distinct
kind codes. A `NO_OP` advances commit/apply position but is never decoded as an
application Command. Snapshot compaction retains a logical index/term boundary
even after whole obsolete segments are deleted. `installSnapshot` keeps a
matching suffix and rejects destruction of conflicting committed history.

The [Segmented Log Format](07-Segmented-Log-Format.md) is the single source of
truth for the current file layout, record codes, checksums, crash ordering,
legacy image migration, and recovery validation.

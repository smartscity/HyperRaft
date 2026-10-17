# Protocol and runtime signals

The Runtime records Raft transitions after its existing transition owner has
changed state. A completed election win increments `raft_elections_total`
with `result="WON"`; an interrupted formal election increments `LOST`.
Leader observations and local wins increment `raft_leader_changes_total`.
Stepdown reasons are typed (`HIGHER_TERM`, `LEADER_CONFLICT`). The metrics do
not decide a term, vote, quorum, or leader.

Replication messages count HyperRaft protocol sends and valid receipts.
Outbound entries and payload bytes count request contents, not Aeron datagram
bytes. Empty replication requests are heartbeats. Backtrack increments after
a correlated negative response actually rewinds the Leader session. That
attempt also increments replication failures with the fixed `LOG_CONFLICT`
reason; stale or unmatched replies do not.
The Group maximum lag gauge derives from published peer progress; individual
peer positions are excluded from Prometheus.

`ReplicaReads` records ReadIndex admission and one terminal completion for
each accepted request. Pending is a node-wide aggregate. The coordinator
records the size of an actual started batch and elapsed quorum confirmation
time. A rejected request records its typed terminal reason without increasing
pending. The queue family totals represent actual `ReplicaInbox` bounded
queues; rejected offers increment a matching fixed queue counter. Queue
gauges never read a mutable queue during HTTP scrape.

Membership change and leadership transfer counters record accepted outcomes
and immediate rejected requests at their Replica owners. Joint duration
records the local observed interval from Joint entry submission (or
reconciliation after failover) through committed Stable completion; it is not
a persisted cluster-wide stopwatch. The Server Query owner records the
ReadIndex apply-barrier wait only after the barrier is confirmed and applied.
State batch size counts committed entries advanced in one Group drain,
including NO_OP and configuration entries.

No per-Group worker, observer queue, or direct synchronous export is added.
Metric handles are bound before event processing. The disabled path uses
prebound no-op handles. A telemetry failure does not change a protocol
response, including backpressure or shutdown behavior.

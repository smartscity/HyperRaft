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
a correlated negative response actually rewinds the Leader session.
The Group maximum lag gauge derives from published peer progress; individual
peer positions are excluded from Prometheus.

`ReplicaReads` records ReadIndex admission and one terminal completion for
each accepted request. Pending is a node-wide aggregate. The coordinator
records the size of an actual started batch and elapsed quorum confirmation
time. A rejected request records its typed terminal reason without increasing
pending. The queue family totals represent actual `ReplicaInbox` bounded
queues; rejected offers increment a matching fixed queue counter. Queue
gauges never read a mutable queue during HTTP scrape.

No per-Group worker, observer queue, or direct synchronous export is added.
Metric handles are bound before event processing. The disabled path uses
prebound no-op handles. A telemetry failure does not change a protocol
response, including backpressure or shutdown behavior.

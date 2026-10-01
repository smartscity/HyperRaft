# State Apply and ReadIndex Batching Signals

Track linearizable read correctness and batching efficiency without per-request cardinality explosion. Group IDs should follow the central cardinality budget, not be exposed indiscriminately across fleets.

| Metric | Type | Purpose |
|---|---|---|
| `hyperraft_readindex_total` | Counter | Barrier attempts/success/failure by bounded result label |
| `hyperraft_readindex_latency_seconds` | Histogram | Fresh quorum confirmation latency |
| `hyperraft_read_batch_size` | Histogram | Queries per confirmed barrier |
| `hyperraft_read_batch_wait_seconds` | Histogram | Time spent forming a batch |
| `hyperraft_read_pending` | Gauge | Bounded per-owner outstanding reads |
| `hyperraft_read_rejected_total` | Counter | Queue/deadline/leadership rejection by bounded reason |
| `hyperraft_read_barrier_invalidations_total` | Counter | Invalidated on term/role/membership change |
| `hyperraft_state_applied_lag_entries` | Gauge | Commit vs Apply lag, required for safe read progress |

Export read P50/P99, confirmations per 1000 reads, max queue occupancy, stale/lease requests rejected, and benchmark comparisons with equivalent JRaft configurations. See `../08-thread-model/13-ReadIndex-Batching.md`.

# StateMachine, Apply and Read Metrics
| Metric | Type | Meaning |
|---|---|---|
| `hyperraft_applied_index` | Gauge | appliedIndex |
| `hyperraft_commit_apply_lag` | Gauge | commitIndex - appliedIndex |
| `hyperraft_apply_batch_entries` | Histogram | entries per apply batch |
| `hyperraft_apply_latency_seconds` | Histogram | committed-to-applied latency |
| `hyperraft_state_machine_apply_seconds` | Histogram | StateMachine apply time |
| `hyperraft_readindex_total` | Counter | ReadIndex results |
| `hyperraft_readindex_latency_seconds` | Histogram | ReadIndex latency |
| `hyperraft_lease_read_total` | Counter | Lease read results |
| `hyperraft_query_latency_seconds` | Histogram | query latency |

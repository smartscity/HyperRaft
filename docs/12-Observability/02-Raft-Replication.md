# Raft, Election, Replication and Commit Metrics
| Metric | Type | Meaning |
|---|---|---|
| `hyperraft_replica_role` | Gauge | encoded role |
| `hyperraft_term` | Gauge | current term |
| `hyperraft_election_total` | Counter | election attempts/results |
| `hyperraft_prevote_total` | Counter | PreVote attempts/results |
| `hyperraft_leader_change_total` | Counter | leader changes |
| `hyperraft_leader_election_seconds` | Histogram | election latency |
| `hyperraft_log_append_total` | Counter | appended entries |
| `hyperraft_log_append_bytes_total` | Counter | logical append bytes |
| `hyperraft_replication_batch_entries` | Histogram | entries per batch |
| `hyperraft_replication_batch_bytes` | Histogram | bytes per batch |
| `hyperraft_replication_retry_total` | Counter | retries/backtracks |
| `hyperraft_replication_inflight` | Gauge | in-flight replication |
| `hyperraft_replica_match_index` | Gauge | peer durable progress |
| `hyperraft_replication_lag` | Gauge | leader lastIndex - peer matchIndex |
| `hyperraft_commit_index` | Gauge | local commitIndex |
| `hyperraft_commit_latency_seconds` | Histogram | proposal-to-commit latency |

Per-peer metrics adapt JRaft-style replicator lag/next-index/inflight ideas subject to cardinality limits.

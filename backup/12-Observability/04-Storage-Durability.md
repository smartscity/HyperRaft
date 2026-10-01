# Storage and Durability Metrics
| Metric | Type | Meaning |
|---|---|---|
| `hyperraft_storage_append_latency_seconds` | Histogram | physical append latency |
| `hyperraft_storage_append_bytes_total` | Counter | physical append bytes |
| `hyperraft_storage_batch_entries` | Histogram | entries per IO batch |
| `hyperraft_storage_fsync_latency_seconds` | Histogram | fsync/force latency |
| `hyperraft_storage_durable_index` | Gauge | local durable progress |
| `hyperraft_storage_bytes` | Gauge | storage usage |
| `hyperraft_log_segment_count` | Gauge | Segment count |
| `hyperraft_storage_error_total` | Counter | failures |

Append completion and durable/fsync completion are distinct signals.

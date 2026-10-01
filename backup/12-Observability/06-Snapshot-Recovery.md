# Snapshot and Recovery Metrics
| Metric | Type | Meaning |
|---|---|---|
| `hyperraft_snapshot_total` | Counter | capture/persist/install result |
| `hyperraft_snapshot_capture_seconds` | Histogram | capture cost |
| `hyperraft_snapshot_encode_seconds` | Histogram | encode/compress cost |
| `hyperraft_snapshot_persist_seconds` | Histogram | persistence latency |
| `hyperraft_snapshot_bytes` | Histogram | size |
| `hyperraft_recovery_seconds` | Histogram | recovery duration |
| `hyperraft_replay_entries_total` | Counter | replay count |
| `hyperraft_recovery_error_total` | Counter | failures |

Diagnostics expose selected recovery anchor, replay range, and invalid-candidate reason.

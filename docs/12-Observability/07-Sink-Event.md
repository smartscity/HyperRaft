# Sink, Event and Cursor Metrics
| Metric | Type | Meaning |
|---|---|---|
| `hyperraft_realtime_sink_delivery_total` | Counter | real-time delivery results |
| `hyperraft_realtime_sink_latency_seconds` | Histogram | handoff-to-ack latency |
| `hyperraft_async_sink_delivery_total` | Counter | async delivery results |
| `hyperraft_async_sink_latency_seconds` | Histogram | async delivery latency |
| `hyperraft_sink_queue_depth` | Gauge | bounded Sink queue depth |
| `hyperraft_sink_cursor_index` | Gauge | acknowledged source index |
| `hyperraft_sink_cursor_lag` | Gauge | source progress - cursor |
| `hyperraft_sink_replay_total` | Counter | replayed deliveries |

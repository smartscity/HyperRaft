# Agent, Queue and Backpressure Metrics
| Metric | Type | Meaning |
|---|---|---|
| `hyperraft_agent_work_seconds` | Histogram | duty-cycle work duration |
| `hyperraft_agent_work_items` | Histogram | items per duty cycle |
| `hyperraft_agent_idle_total` | Counter | idle events |
| `hyperraft_queue_depth` | Gauge | queue depth |
| `hyperraft_queue_capacity` | Gauge | queue capacity |
| `hyperraft_queue_high_watermark_total` | Counter | high-watermark crossings |
| `hyperraft_backpressure_total` | Counter | backpressure by channel |

Covers ReplicaAgent, StateAgent, StorageAgent, SnapshotAgent, RealTimeSinkAgent, AsyncSinkAgent, ArchiveAgent.

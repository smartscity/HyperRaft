# Compression Threading

Compression follows data ownership. HyperRaft does not create a generic `CompressionAgent` in the initial design.

| Data Path | Algorithm Initial | Execution Owner | Reason |
|---|---|---|---|
| peer/client wire payload | `LZ4` optional | ReplicaAgent + Codec inline | bounded low-latency work |
| Snapshot payload | `LZ4` optional | SnapshotAgent | background CPU work |
| archived Snapshot/Log | `LZ4` initially; GZIP reserved | ArchiveAgent | cold-path work |
| Real-time Sink payload | adapter-defined | RealTimeSinkAgent / Sink adapter | downstream concern |
| Async Sink payload | adapter-defined | AsyncSinkAgent / Sink adapter | downstream concern |

## Hot Path Rule

Wire compression is threshold-based and bounded. Small messages should normally remain uncompressed when compression overhead exceeds bandwidth savings.

GZIP is forbidden on ReplicaAgent/StateAgent Hot Paths.

## Backpressure

Compression cannot create an unbounded staging queue. If background compression cannot keep up, Snapshot/Archive/Sink queues apply their normal bounded backpressure policy.

## Representation Rule

Wire compression is a transport representation only. It does not change logical LogEntry or Runtime output identity.

Snapshot/archive compressed artifacts record algorithm/version metadata so recovery can fail closed on unsupported formats. Compression never creates an unbounded staging queue.

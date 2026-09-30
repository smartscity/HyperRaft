# Runtime Queue and Physical Records

## Runtime Queue Records

| Queue Record | Producer | Consumer | Minimum Fields |
|---|---|---|---|
| `DurabilityWorkRecord` | `ReplicaAgent` | `StorageAgent` | GroupId, index/range, buffer handle, generation |
| `DurabilityCompletionRecord` | `StorageAgent` | `ReplicaAgent` | GroupId, durableIndex, result, generation |
| `StateWorkRecord` | `ReplicaAgent` | `StateAgent` | GroupId, committedFrom, committedTo, generation |
| `StateProgressRecord` | `StateAgent` | `ReplicaAgent` | GroupId, appliedIndex, result |
| `SnapshotWorkRecord` | `StateAgent` | `SnapshotAgent` | GroupId, Snapshot handle, generation |
| `SinkDeliveryRecord` | `StateAgent` | Sink Agent | SinkId, EventPosition, event handle, generation |

Exact physical word layout is frozen before implementation.

## Physical Records

Physical Segment layout, checksums, alignment, wire headers, queue word layout, and Snapshot file encoding belong to Codec/Storage design.

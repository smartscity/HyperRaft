# Runtime Agent Classes

## Runtime Classes

Runtime execution ownership is defined in `../08-thread-model/`.

### ReplicaAgent
Protocol executor for multiple local Replicas.

### StateAgent
Single-writer executor for Application State and StateMachine execution.

### StorageAgent
Single owner of local physical durability IO.

### SnapshotAgent
Background Snapshot serialization/compression/verification executor.

### RealTimeSinkAgent
Latency-priority committed-event delivery executor and Cursor owner. It never participates in source Raft quorum and never mutates source authoritative State.

### AsyncSinkAgent
Throughput/retry-priority asynchronous Sink delivery and Cursor owner.

### ArchiveAgent
Optional remote object-storage/archive IO executor.

Recovery and lifecycle coordination are execution phases, not permanent per-Group Agents.

The initial design intentionally has no generic TransportAgent, CompressionAgent, RecoveryAgent, TimerAgent, or Agent-per-Group.

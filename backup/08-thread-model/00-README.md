# HyperRaft Thread Model — Source of Truth

Every mutable runtime state and potentially blocking operation has one explicit execution owner. **No thread per Group, no hidden Executor, no unbounded queue, and no direct blocking calls in ReplicaAgent/StateAgent.** Core agent counts below are per Node. Baselines require benchmark and memory-envelope validation before declaring production defaults.

| Owner | Default threads per Node | Duties | Config |
|---|---:|---|---|
| ReplicaAgent | 1 | consensus, replication, ReadIndex Batching and Aeron poll | `hyperraft.runtime.replicaAgents` |
| StateAgent | 1 | deterministic Apply + ordered Query | `hyperraft.runtime.stateAgents` |
| StorageAgent | 1 | ordered WAL/fsync/snapshot local IO | `hyperraft.runtime.storageAgents` |
| SnapshotAgent | 1 | stable checkpoint encoding/compression | `hyperraft.runtime.snapshotAgents` |
| RealTimeSinkAgent | 1 when enabled | matching/low-latency event delivery | `hyperraft.runtime.realTimeSinkAgents` |
| AsyncSinkAgent | 1 when enabled | Kafka/async delivery | `hyperraft.runtime.asyncSinkAgents` |
| ArchiveAgent | 1 when enabled | S3/cold I/O coordination | `hyperraft.runtime.archiveAgents` |

Recovery and shutdown are **phases**, not permanent threads. External Aeron/Kafka/JVM/HTTP threads are accounted separately. `RuntimeThreadFactory` is the only construction entrypoint for all HyperRaft-owned Agent threads and bounded Executors.

| Design | Document |
|---|---|
| Unified thread creation, budgets, rejection policy | `Thread-Resource-Factory.md` |
| Replica owner | `01-ReplicaAgent.md` |
| State owner | `02-StateAgent.md` |
| Storage owner | `03-StorageAgent.md` |
| Snapshot owner | `04-SnapshotAgent.md` |
| Real-time Sink owner | `05-RealTimeSinkAgent.md` |
| Async Sink owner | `06-AsyncSinkAgent.md` |
| Archive owner | `07-ArchiveAgent.md` |
| Recovery ownership | `08-Recovery-Execution.md` |
| Shutdown | `09-Lifecycle-Shutdown.md` |
| Compression | `10-Compression-Threading.md` |
| External threads | `11-External-Threads.md` |
| Bounded handoff / queue defaults | `12-Queue-Handoff.md` |
| ReadIndex Batching | `13-ReadIndex-Batching.md` |

```mermaid
flowchart LR
    A[Aeron client and peers] --> RA[ReplicaAgent: consensus and ReadBatcher]
    RA -->|durability queue| ST[StorageAgent]
    ST -->|reserved completion| RA
    RA -->|committed state queue| SA[StateAgent]
    SA -->|progress and QueryCompletion| RA
    SA -->|stable capture| SP[SnapshotAgent]
    SP -->|local persistence| ST
    ST -->|verified durable snapshot| SP
    SP -->|after local publication| AR[ArchiveAgent]
    SA -->|durable event notification| RT[RealTimeSinkAgent]
    SA -->|durable event notification| AS[AsyncSinkAgent]
    RT --> MATCH[Independent Matching Group]
    AS --> KAF[Kafka]
    AR --> S3[S3]
```

Authoritative cross-Agent queue capacities and saturation policies are maintained only in `12-Queue-Handoff.md`; bounded executor queues are specified by the thread resource factory document.

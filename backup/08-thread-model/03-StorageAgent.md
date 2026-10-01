# StorageAgent


## Thread Configuration

| Config | Default | Meaning |
|---|---:|---|
| `hyperraft.runtime.storageAgents` | `1` | StorageAgent threads per Node |
| `hyperraft.runtime.storageAgent.batchSize` | `128` | Maximum IO records coalesced per bounded write batch |
| `hyperraft.runtime.storageAgent.forcePolicy` | `BATCH` | Durability force policy subject to correctness requirements |

One StorageAgent is the default to preserve ordered sequential IO. More than one requires explicit storage sharding/device ownership.

`StorageAgent` is the single owner of local physical durability work.

| Work | Ownership |
|---|---|
| local Log append | Exclusive IO owner |
| batch/sequential write | Exclusive IO owner |
| fsync / force | Exclusive IO owner |
| recovery Log/Snapshot read | IO owner |
| local Snapshot persistence | IO owner |
| durability completion publication | Exclusive |

```mermaid
flowchart TD
    Q["Poll Durability Work"] --> B["Batch compatible writes"]
    B --> W["Sequential append"]
    W --> F["force / fsync"]
    F --> C["Publish durable completion"]
    C --> Q
```

StorageAgent does not decide Raft commit, execute StateMachine, call S3/Kafka, or perform expensive compression.

## Unified resource policy

Durability work and completion capacities require **paired credits**, not optimistic equal-size queues. The owning ReplicaAgent stops admission before work whose completion cannot be reserved. Refer to `12-Queue-Handoff.md`. Values are benchmark-to-validate starting points, not independently tunable promises.

## Durability Completion Semantics

A durability completion is published only after the configured force/fsync policy for the covered range has completed successfully.

For the initial RPO=0 Raft policy:

- Leader self progress is credited only from this completion;
- Follower replication ACK that advances durable `matchIndex` is sent only after this completion;
- an in-memory append is never reported as durable progress.

Batching may cover multiple contiguous LogEntry values, but completion identifies the exact durable high-water index.

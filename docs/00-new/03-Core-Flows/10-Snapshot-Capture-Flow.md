# Snapshot Capture Flow

## Goal

Capture a durable recovery checkpoint.

```mermaid
sequenceDiagram
    participant G as GroupRuntime
    participant SC as SnapshotCoordinator
    participant SM as StateMachine
    participant SS as SnapshotStorage
    participant LS as LogStorage
    participant S3 as S3 Adapter

    G->>SC: capture(groupId)
    SC->>SM: capture consistent state
    SM-->>SC: snapshot data
    SC->>SS: save(Snapshot, data)
    opt remote archive
        SC->>S3: upload snapshot
    end
    SC->>LS: establish compaction boundary
```

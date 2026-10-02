# Local Recovery Flow

## Goal

Restore one local Replica to a valid runnable state.

```mermaid
sequenceDiagram
    participant RC as RecoveryCoordinator
    participant MS as MetadataStorage
    participant SS as SnapshotStorage
    participant LS as LogStorage
    participant SM as StateMachine
    participant RR as ReplicaRuntime

    RC->>MS: load(groupId)
    MS-->>RC: RaftMetadata

    RC->>SS: latest(groupId)
    alt Snapshot exists
        SS-->>RC: Snapshot
        RC->>SS: load(snapshotId)
        SS-->>RC: snapshot data
        RC->>SM: restore(snapshot)
    else No Snapshot
        SS-->>RC: empty
    end

    RC->>LS: firstIndex()/lastIndex()
    RC->>LS: get(entries after snapshot)
    loop committed entries
        RC->>SM: apply(command)
    end

    RC->>RR: restore term / role / indexes
    RR-->>RC: ready
```

## Key Invariants

- Server / Runtime initialize the existing `MetadataStorage`, `SnapshotStorage`, and `LogStorage` contracts from the fixed `StorageConfig` before this recovery flow begins.
- `currentTerm` / `votedFor` must survive restart.
- Snapshot restore precedes post-snapshot log replay.
- Uncommitted entries must not be applied.

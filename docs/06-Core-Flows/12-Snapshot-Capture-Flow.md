# Snapshot Capture Flow

## Goal

Capture one fully applied Group state and compact its log only after durable
Snapshot publication. The payload and manifest format is owned by
[Snapshot Storage](../05-Code-Level-Design/05-Storage/03-Snapshot.md).

```mermaid
sequenceDiagram
    participant API as HyperRaftServer
    participant SS as SnapshotService / SnapshotGroup
    participant AS as ApplyCoordinator / State stripe
    participant SM as SnapshotStateMachine
    participant IO as Shared Snapshot worker
    participant FS as SnapshotStorage
    participant LS as LogStorage

    API->>SS: captureSnapshot(groupId)
    SS->>SS: admit one active capture for Group
    SS->>AS: capture(groupId, machine)
    AS->>SM: capture at actual appliedIndex
    SM-->>AS: immutable SnapshotImage
    AS-->>SS: image, appliedIndex, term(appliedIndex)
    SS->>IO: save image
    IO->>FS: stream payload; force; validate; publish manifest/pointer
    FS-->>IO: durable SnapshotDescriptor
    IO->>LS: compactPrefix(lastIncludedIndex, lastIncludedTerm)
    IO-->>SS: complete caller future
```

Apply and capture are serial on the Group's State stripe. The storage worker
does not mutate business state. A failed capture or save reports failure and
leaves the required log prefix available. A crash after publication and before
compaction is reconciled by startup recovery.

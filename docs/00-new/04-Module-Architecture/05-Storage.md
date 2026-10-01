# 04.05 hyperraft-storage

## Responsibility

Owns durable local storage and recovery data.

## Package Layout

```text
io.hyperraft.storage
├── log
│   └── LogStorage
│
├── metadata
│   ├── RaftMetadata
│   └── MetadataStorage
│
├── snapshot
│   └── SnapshotStorage
│
├── segment
│   ├── Segment
│   └── SegmentIndex
│
└── recovery
    ├── RecoveryScanner
    └── RecoveryResult
```

`Log` and `LogEntry` remain in:

```text
io.hyperraft.core.log
├── Log
└── LogEntry
```

`Snapshot` remains in:

```text
io.hyperraft.core.snapshot
└── Snapshot
```

## Boundary

Does not contain:

```text
Consensus algorithm
Replication policy
StateMachine execution
Transport implementation
Runtime orchestration
S3-specific adapter implementation
```

`WAL` is not modeled as a separate top-level abstraction.

`LogStorage` is responsible for durable Raft Log persistence.

`SnapshotStorage` persists the Core `Snapshot` domain object and its snapshot data.

## Dependencies

```text
hyperraft-storage
├── hyperraft-core
├── hyperraft-tools
└── hyperraft-observability
```

## Design Notes

`log.LogStorage` is the Raft Log storage abstraction.

`snapshot.SnapshotStorage` is the Snapshot storage abstraction.

`segment.*` is an internal segmented-file implementation detail and must not become a cross-module public API.

`Segment` contains its own segment metadata such as `baseIndex`, `lastIndex`, and `createdAt`.
# 04.05 hyperraft-storage

## Responsibility

Owns durable local storage and recovery data.

The current restart/replay implementation uses `file.AtomicStorageFile`,
`election.FileElectionMetadataStorage`, and `log.FileLogStorage`. Each Group's
atomic log image stores both entries and the committed boundary with a checksum.
Storage owns file integrity and replacement, while Runtime owns business replay.
Snapshot storage is active: `snapshot.FileSnapshotStorage` streams and validates
Group-local payloads and atomically publishes their manifest pointer. The
segment and storage recovery scanner layout below remains future design.

## Package Layout

```text
io.hyperraft.storage
├── config
│   └── StorageConfig
│
├── log
│   └── LogStorage
│
├── metadata
│   ├── RaftMetadata
│   └── MetadataStorage
│
├── snapshot
│   ├── SnapshotStorage
│   ├── SnapshotDescriptor
│   ├── SnapshotReader / IncomingSnapshot
│   └── FileSnapshotStorage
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
└── hyperraft-tools
```

## Design Notes

`log.LogStorage` is the Raft Log storage abstraction.

`config.StorageConfig` is the current fixed `Path directory` local persistence
root. Server assembles per-Group `FileLogStorage`, election metadata storage,
and `FileSnapshotStorage` from it. The current log uses one checksummed atomic
image with a persisted compacted index/term boundary; segmented files and
their tuning remain future design. No Storage provider selection is active.

`snapshot.SnapshotStorage` is the Snapshot storage abstraction.

`segment.*` is an internal segmented-file implementation detail and must not become a cross-module public API.

`Segment` contains its own segment metadata such as `baseIndex`, `lastIndex`, and `createdAt`.

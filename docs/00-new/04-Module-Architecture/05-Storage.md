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
│   ├── SnapshotMetadata
│   └── SnapshotStorage
│
├── segment
│   ├── Segment
│   ├── SegmentIndex
│   └── SegmentMetadata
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

## Boundary

Does not contain:

```text
Consensus algorithm
Replication policy
StateMachine execution
Transport implementation
Runtime Agent
S3-specific adapter implementation
```

`WAL` is not modeled as a separate top-level abstraction.

`LogStorage` is responsible for durable Raft Log persistence and may internally use segmented append-only files, OS page cache, fsync, or another storage engine.

## Dependencies

```text

hyperraft-storage
├── hyperraft-core
├── hyperraft-tools
└── hyperraft-observability
```

## Design Notes

`log.LogStorage` is the storage abstraction.

`segment.*` is an internal segmented-file implementation detail and must not become a cross-module public API.

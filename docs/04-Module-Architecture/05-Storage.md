# 04.05 hyperraft-storage

## Responsibility

Owns durable local storage and recovery data.

The current restart/replay implementation uses `file.AtomicStorageFile`,
`election.FileElectionMetadataStorage`, and `log.FileLogStorage`. Each Group's
atomic log image stores both entries and the committed boundary with a checksum.
Storage owns file integrity and replacement, while Runtime owns business replay.
The segment, snapshot, and storage recovery scanner layout below is future design.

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

`config.StorageConfig` is the fixed first-version configuration record: `Path dataDirectory` is the local persistence root, `long segmentSize` is the Log segment file size, and `boolean sync` requires durable synchronization after append when true. The recommended default is `sync = true`. Server / Runtime directly initialize HyperRaft's segmented-file `LogStorage`, `MetadataStorage`, and `SnapshotStorage` from this configuration. The first version has no Storage provider selection.

`snapshot.SnapshotStorage` is the Snapshot storage abstraction.

`segment.*` is an internal segmented-file implementation detail and must not become a cross-module public API.

`Segment` contains its own segment metadata such as `baseIndex`, `lastIndex`, and `createdAt`.

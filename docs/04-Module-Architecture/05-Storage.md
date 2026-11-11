# 04.05 hyperraft-storage

## Responsibility

Owns durable local storage and recovery data.

The current implementation uses `file.AtomicStorageFile`,
`election.FileElectionMetadataStorage`, and segmented `log.FileLogStorage`.
Each Group has checksummed sequential segment records and a bounded, synchronously
forced metadata journal for its committed and Snapshot boundaries. A v2 format
guard rejects unsafe old-binary rollback; infrequent journal checkpoints use atomic
replacement. Active data and journal channels have an explicit close lifecycle. Storage owns file integrity,
segment cleanup, and index rebuilding; Runtime owns business replay. The binary
schema and crash order have one owner in [Segmented Log Format](../05-Code-Level-Design/05-Storage/07-Segmented-Log-Format.md).
Snapshot storage is active: `snapshot.FileSnapshotStorage` streams and validates
Group-local payloads and atomically publishes their manifest pointer. The
segment scanner stays internal to Storage.

## Package Layout

```text
io.hyperraft.storage
├── config
│   └── StorageConfig
│
├── election
│   ├── ElectionMetadata / ElectionMetadataStorage
│   └── FileElectionMetadataStorage / ElectionMetadataCodec
│
├── file
│   ├── AtomicStorageFile
│   ├── ReplicaStorageDirectory
│   └── FileReplicaHostingCatalog
│
├── log
│   ├── LogStorage / FileLogStorage
│   ├── LogSegment / SegmentCatalog
│   ├── LogMetadataJournal / LogMetadataJournalCodec / ActiveSegmentWriter
│   ├── LogRecordCodec / DurableLogMetadata
│   └── LogFileCodec (legacy migration)
│
├── snapshot
│   ├── SnapshotStorage
│   ├── SnapshotDescriptor
│   ├── SnapshotReader / IncomingSnapshot
│   └── FileSnapshotStorage
```

The logical `Log` is a domain concept, not a current Core Java class.
`LogEntry` remains in:

```text
io.hyperraft.core.log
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

`config.StorageConfig` supplies the local persistence root and bounded segment
byte limit. Server assembles per-Group `FileLogStorage`, election metadata
storage, and `FileSnapshotStorage` from it. No Storage provider selection is
active.

`snapshot.SnapshotStorage` is the Snapshot storage abstraction.

`log.LogSegment` and `log.SegmentCatalog` are internal segmented-file details
and must not become cross-module public APIs. Runtime retains the committed
business replay responsibility.


## Retained earlier design text

The material below is retained for traceability. Current implementation facts
above take precedence; retaining a sketch does not approve or implement it,
and this alignment does not declare Architecture Freeze.

<details>
<summary>Earlier design text (preserved verbatim)</summary>

# 04.05 hyperraft-storage

## Responsibility

Owns durable local storage and recovery data.

The current implementation uses `file.AtomicStorageFile`,
`election.FileElectionMetadataStorage`, and segmented `log.FileLogStorage`.
Each Group has checksummed sequential segment records and small atomic durable
metadata for its committed and Snapshot boundaries. Storage owns file integrity,
segment cleanup, and index rebuilding; Runtime owns business replay. The binary
schema and crash order have one owner in [Segmented Log Format](../05-Code-Level-Design/05-Storage/07-Segmented-Log-Format.md).
Snapshot storage is active: `snapshot.FileSnapshotStorage` streams and validates
Group-local payloads and atomically publishes their manifest pointer. The
segment scanner stays internal to Storage.

## Package Layout

```text
io.hyperraft.storage
├── config
│   └── StorageConfig
│
├── election
│   ├── ElectionMetadata / ElectionMetadataStorage
│   └── FileElectionMetadataStorage / ElectionMetadataCodec
│
├── file
│   ├── AtomicStorageFile
│   ├── ReplicaStorageDirectory
│   └── FileReplicaHostingCatalog
│
├── log
│   ├── LogStorage / FileLogStorage
│   ├── LogSegment / SegmentCatalog
│   ├── LogRecordCodec / DurableLogMetadata
│   └── LogFileCodec (legacy migration)
│
├── snapshot
│   ├── SnapshotStorage
│   ├── SnapshotDescriptor
│   ├── SnapshotReader / IncomingSnapshot
│   └── FileSnapshotStorage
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

`config.StorageConfig` supplies the local persistence root and bounded segment
byte limit. Server assembles per-Group `FileLogStorage`, election metadata
storage, and `FileSnapshotStorage` from it. No Storage provider selection is
active.

`snapshot.SnapshotStorage` is the Snapshot storage abstraction.

`log.LogSegment` and `log.SegmentCatalog` are internal segmented-file details
and must not become cross-module public APIs. Runtime retains the committed
business replay responsibility.

</details>

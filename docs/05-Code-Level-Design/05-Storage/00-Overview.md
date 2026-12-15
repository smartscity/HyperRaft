# 05.05 hyperraft-storage

```text
io.hyperraft.storage
├── config
│   └── StorageConfig
├── election
│   └── FileElectionMetadataStorage / ElectionMetadataCodec
├── file
│   └── AtomicStorageFile / ReplicaStorageDirectory
├── log
│   └── FileLogStorage / LogSegment / SegmentCatalog / LogRecordCodec
└── snapshot
```

The current default uses HyperRaft's segmented-file Raft log, separate election metadata, and streamed Snapshot storage. Server and Runtime initialize the existing Storage ports from `StorageConfig`. Segment internals remain inside this module. The [segmented log format](07-Segmented-Log-Format.md) owns v1 and the shared segment records. The [experimental publication journal](08-Publication-Journal.md) defines v2 recovery and checkpoint ordering on fresh logs.

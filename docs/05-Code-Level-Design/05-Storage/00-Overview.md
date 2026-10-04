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

The current default uses HyperRaft's segmented-file Raft log, separate election metadata, and streamed Snapshot storage. Server / Runtime initialize the existing Storage ports from `StorageConfig`; segment internals remain inside this module. The [segmented log format and durability design](07-Segmented-Log-Format.md) owns the on-disk schema and recovery ordering.

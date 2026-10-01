# 05.05 hyperraft-storage

```text
io.hyperraft.storage
├── config
│   └── StorageConfig
├── log
├── metadata
├── snapshot
├── segment
└── recovery
```

The first version uses HyperRaft's segmented-file storage. Server / Runtime initialize `LogStorage`, `MetadataStorage`, and `SnapshotStorage` from the fixed [StorageConfig](05-Config.md); the existing storage interfaces remain the access contracts.

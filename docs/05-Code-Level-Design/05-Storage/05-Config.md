# Storage Configuration

```java
// io.hyperraft.storage.config
import java.nio.file.Path;

public record StorageConfig(
        Path dataDirectory,
        long segmentSize,
        boolean sync
) {}
```

`dataDirectory` is HyperRaft's local persistence root; `segmentSize` is the Log segment file size; `sync` requires durable synchronization after append when true. The recommended default is `sync = true`. In the first version, Server / Runtime use this configuration to initialize HyperRaft's segmented-file `LogStorage`, `MetadataStorage`, and `SnapshotStorage` directly. There is no Storage provider selection.

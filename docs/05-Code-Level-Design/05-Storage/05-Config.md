# Storage Configuration

```java
public record StorageConfig(Path directory, int segmentBytes) {
    public StorageConfig(Path directory) {
        this(directory, DEFAULT_SEGMENT_BYTES);
    }
}
```

`directory` is the local persistence root. `segmentBytes` sets byte-based
rotation, defaults to 16 MiB, and is constrained to 64 KiB–1 GiB. The Spring
Boot property is `hyperraft.storage.segment-bytes`. Restart may use a different
limit without invalidating already written segments; the new limit governs
future rotation. No physical preallocation is performed.

Durable force is mandatory for every accepted append batch. There is no
`sync = false` option because the existing follower ACK and leader local
completion contracts require durable records. Storage owns no per-Group
executor, and there is no Storage provider selection.

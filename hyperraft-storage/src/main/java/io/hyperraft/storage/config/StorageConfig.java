package io.hyperraft.storage.config;

import java.nio.file.Path;
import java.util.Objects;

/**
 * Local storage root and bounded byte-based Raft log segment size.
 */
public record StorageConfig(Path directory, int segmentBytes) {
    public static final int DEFAULT_SEGMENT_BYTES = 16 * 1024 * 1024;

    public StorageConfig(Path directory) {
        this(directory, DEFAULT_SEGMENT_BYTES);
    }

    public StorageConfig {
        Objects.requireNonNull(directory, "directory");
        if (segmentBytes < 64 * 1024 || segmentBytes > 1024 * 1024 * 1024) {
            throw new IllegalArgumentException("segmentBytes outside 64 KiB..1 GiB");
        }
    }
}

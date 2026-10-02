package io.hyperraft.storage.config;

import java.nio.file.Path;
import java.util.Objects;

public record StorageConfig(Path directory) {
    public StorageConfig {
        Objects.requireNonNull(directory, "directory");
    }
}

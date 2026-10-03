package io.hyperraft.tools.concurrent;

import java.util.Objects;

/**
 * A bounded execution lane, independent of any Client, Server, or Group.
 */
public record ExecutorSpec(
        String name, int parallelism, int queueCapacity, ShutdownPolicy shutdown) {
    public ExecutorSpec {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(shutdown, "shutdown");
        if (name.isBlank() || parallelism < 1 || queueCapacity < 1) {
            throw new IllegalArgumentException("invalid executor specification");
        }
    }
}

package io.hyperraft.core.identity;

import java.util.Objects;

/**
 * Content identity of a Snapshot payload, encoded as lowercase SHA-256 hex.
 */
public record SnapshotId(String value) {
    public SnapshotId {
        Objects.requireNonNull(value, "value");
        if (!value.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException("snapshot ID must be SHA-256 hex");
        }
    }
}

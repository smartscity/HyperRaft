package io.hyperraft.core.leadership;

import java.util.Objects;
import java.util.UUID;

/**
 * Identifies one lifetime of a local Replica, independently of its durable term.
 *
 * <p>Assembly creates a new value before admitting messages. Recovery never
 * restores this value from business snapshots or election metadata.
 */
public record ReplicaIncarnation(UUID value) {
    public ReplicaIncarnation {
        Objects.requireNonNull(value, "value");
    }

    /**
     * Creates the identity for a newly assembled Replica lifetime.
     */
    public static ReplicaIncarnation fresh() {
        return new ReplicaIncarnation(UUID.randomUUID());
    }
}

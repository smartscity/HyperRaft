package io.hyperraft.control.operation;

import java.util.Objects;
import java.util.UUID;

/**
 * Stable identity of one admitted Control mutation.
 */
public record OperationId(UUID value) {
    public OperationId {
        Objects.requireNonNull(value, "value");
    }

    public static OperationId create() {
        return new OperationId(UUID.randomUUID());
    }
}

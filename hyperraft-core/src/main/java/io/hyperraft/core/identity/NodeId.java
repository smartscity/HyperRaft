package io.hyperraft.core.identity;

import java.util.Objects;

public record NodeId(String value) {
    public NodeId {
        Objects.requireNonNull(value, "value");
        if (value.isBlank() || value.equals("0")) {
            throw new IllegalArgumentException("nodeId");
        }
    }
}

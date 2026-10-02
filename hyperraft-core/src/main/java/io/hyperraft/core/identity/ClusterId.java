package io.hyperraft.core.identity;

import java.util.Objects;

public record ClusterId(String value) {
    public ClusterId {
        Objects.requireNonNull(value, "value");
        if (value.isBlank() || value.equals("0")) {
            throw new IllegalArgumentException("clusterId");
        }
    }
}

package io.hyperraft.core.identity;

import java.util.Objects;

public record GroupId(String value) {
    public GroupId {
        Objects.requireNonNull(value, "value");
        if (value.isBlank() || value.equals("0")) {
            throw new IllegalArgumentException("groupId");
        }
    }
}

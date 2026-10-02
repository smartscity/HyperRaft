package io.hyperraft.runtime.config;

import java.time.Duration;
import java.util.Objects;

public record ElectionConfig(
        Duration timeoutMin,
        Duration timeoutMax,
        Duration heartbeatInterval
) {
    public ElectionConfig {
        Objects.requireNonNull(timeoutMin, "timeoutMin");
        Objects.requireNonNull(timeoutMax, "timeoutMax");
        Objects.requireNonNull(heartbeatInterval, "heartbeatInterval");
        if (heartbeatInterval.isZero() || heartbeatInterval.isNegative()
                || timeoutMin.compareTo(heartbeatInterval) <= 0
                || timeoutMax.compareTo(timeoutMin) <= 0) {
            throw new IllegalArgumentException(
                    "require 0 < heartbeatInterval < timeoutMin < timeoutMax");
        }
    }
}

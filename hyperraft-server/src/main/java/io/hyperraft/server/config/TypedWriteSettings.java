package io.hyperraft.server.config;

import java.time.Duration;
import java.util.Objects;

/**
 * Bounded server write admission and shared apply execution settings.
 */
public record TypedWriteSettings(int stateStripes, int maxEntriesPerDrain,
                                 int maxPendingWrites, Duration pendingTimeout,
                                 io.hyperraft.runtime.config.AppendSettings appends) {
    public TypedWriteSettings(int stateStripes, int maxEntriesPerDrain,
                              int maxPendingWrites, Duration pendingTimeout) {
        this(stateStripes, maxEntriesPerDrain, maxPendingWrites, pendingTimeout,
                io.hyperraft.runtime.config.AppendSettings.defaults());
    }
    public TypedWriteSettings {
        Objects.requireNonNull(pendingTimeout, "pendingTimeout");
        Objects.requireNonNull(appends, "appends");
        if (stateStripes < 1 || maxEntriesPerDrain < 1 || maxPendingWrites < 1
                || pendingTimeout.isZero() || pendingTimeout.isNegative()) {
            throw new IllegalArgumentException("invalid typed write settings");
        }
    }

    public static TypedWriteSettings defaults() {
        return new TypedWriteSettings(2, 64, 256, Duration.ofSeconds(30));
    }
}

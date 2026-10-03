package io.hyperraft.server.config;

import java.time.Duration;
import java.util.Objects;

/**
 * Bounded server write admission and shared apply execution settings.
 */
public record TypedWriteSettings(int stateStripes, int maxEntriesPerDrain,
                                 int maxPendingWrites, Duration pendingTimeout) {
    public TypedWriteSettings {
        Objects.requireNonNull(pendingTimeout, "pendingTimeout");
        if (stateStripes < 1 || maxEntriesPerDrain < 1 || maxPendingWrites < 1
                || pendingTimeout.isZero() || pendingTimeout.isNegative()) {
            throw new IllegalArgumentException("invalid typed write settings");
        }
    }

    public static TypedWriteSettings defaults() {
        return new TypedWriteSettings(2, 64, 256, Duration.ofSeconds(30));
    }
}

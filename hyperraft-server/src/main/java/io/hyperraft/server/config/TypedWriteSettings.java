package io.hyperraft.server.config;

import java.time.Duration;
import java.util.Objects;

/** Bounded server write admission and shared apply execution settings. */
public record TypedWriteSettings(int stateStripes, int maxEntriesPerDrain,
                                 Duration slowApplyThreshold, int maxPendingWrites,
                                 Duration pendingTimeout) {
    public TypedWriteSettings {
        Objects.requireNonNull(slowApplyThreshold, "slowApplyThreshold");
        Objects.requireNonNull(pendingTimeout, "pendingTimeout");
        if (stateStripes < 1 || maxEntriesPerDrain < 1 || maxPendingWrites < 1
                || slowApplyThreshold.isZero() || slowApplyThreshold.isNegative()
                || pendingTimeout.isZero() || pendingTimeout.isNegative()) {
            throw new IllegalArgumentException("invalid typed write settings");
        }
    }

    public static TypedWriteSettings defaults() {
        return new TypedWriteSettings(2, 64, Duration.ofMillis(100),
                256, Duration.ofSeconds(30));
    }
}

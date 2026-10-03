package io.hyperraft.runtime.config;

import java.time.Duration;
import java.util.Objects;

/**
 * Bounded Group-local read admission and shared execution thresholds.
 */
public record ReadSettings(int maxBatchSize, Duration maxBatchDelay,
                           int maxPendingReadsPerGroup, Duration pendingTimeout,
                           Duration slowQueryThreshold) {
    public ReadSettings {
        Objects.requireNonNull(maxBatchDelay, "maxBatchDelay");
        Objects.requireNonNull(pendingTimeout, "pendingTimeout");
        Objects.requireNonNull(slowQueryThreshold, "slowQueryThreshold");
        if (maxBatchSize < 1 || maxPendingReadsPerGroup < 1
                || maxBatchDelay.isNegative() || maxBatchDelay.isZero()
                || pendingTimeout.isNegative() || pendingTimeout.isZero()
                || slowQueryThreshold.isNegative() || slowQueryThreshold.isZero()) {
            throw new IllegalArgumentException("invalid read settings");
        }
    }

    public static ReadSettings defaults() {
        return new ReadSettings(64, Duration.ofNanos(250_000), 256,
                Duration.ofSeconds(30), Duration.ofMillis(100));
    }
}

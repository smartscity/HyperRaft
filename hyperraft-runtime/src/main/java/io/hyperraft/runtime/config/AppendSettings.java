package io.hyperraft.runtime.config;

import java.time.Duration;
import java.util.Objects;

/**
 * Bounds one Replica's append ingress and opportunistic storage batches.
 *
 * <p>Waiting starts at admission of the oldest request, using a monotonic clock.
 * Zero wait drains available work immediately. Byte limits include the 33-byte
 * storage record envelope; one payload remains limited to 32 KiB.
 */
public record AppendSettings(int capacity, long queuedBytes, int maxEntries,
                             int maxBytes, Duration maxWait) {
    public AppendSettings {
        Objects.requireNonNull(maxWait, "maxWait");
        if (capacity < 1 || capacity > 4096 || queuedBytes < 32768 + 33
                || queuedBytes > 128L * 1024 * 1024 || maxEntries < 1 || maxEntries > 32
                || maxBytes < 32768 + 33 || maxBytes > 48 * 1024
                || maxWait.isNegative() || maxWait.compareTo(Duration.ofMillis(10)) > 0) {
            throw new IllegalArgumentException("invalid append batch bounds");
        }
    }

    public static AppendSettings defaults() {
        return new AppendSettings(4096, 64L * 1024 * 1024, 32, 48 * 1024, Duration.ZERO);
    }
}

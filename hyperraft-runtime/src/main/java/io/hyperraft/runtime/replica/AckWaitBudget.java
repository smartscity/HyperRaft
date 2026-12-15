package io.hyperraft.runtime.replica;

import java.time.Duration;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.experimental.Accessors;

/**
 * Bounds the next unresolved publication using dispatcher time only.
 *
 * <p>Only on-time tail confirmations contribute. Four observations are
 * required to shrink, while one slow confirmation can restore headroom.
 * The owner resets on expiry or a new epoch. No live deadline is changed.
 */
final class AckWaitBudget {
    private static final int BLOCK_SIZE = 4;
    private static final long FLOOR = Duration.ofMillis(8).toNanos();

    private final long limit;
    @Getter(AccessLevel.PACKAGE)
    @Accessors(fluent = true)
    private long nanos;
    private long peak;
    private int samples;

    AckWaitBudget(long limit) {
        this.limit = limit;
        reset();
    }

    /**
     * Receives an elapsed interval shorter than the current bounded credit.
     */
    void observe(long elapsed) {
        peak = Math.max(peak, elapsed);
        long margin = Math.min(limit, Math.max(FLOOR, peak * 2));
        if (++samples == BLOCK_SIZE) {
            nanos = Math.max(margin, nanos - nanos / 8);
            peak = 0;
            samples = 0;
        } else {
            nanos = Math.max(nanos, margin);
        }
    }

    void reset() {
        nanos = limit;
        peak = 0;
        samples = 0;
    }
}

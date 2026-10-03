package io.hyperraft.client.request;

import java.time.Duration;

/**
 * Validates the caller's finite timeout before any admission credit or encoding
 * work.
 */
final class RequestDeadline {
    private RequestDeadline() {}

    static long after(Duration timeout) {
        if (timeout.isZero() || timeout.isNegative()) {
            throw new IllegalArgumentException("timeout");
        }
        try {
            return Math.addExact(System.nanoTime(), timeout.toNanos());
        } catch (ArithmeticException failure) {
            throw new IllegalArgumentException("timeout is too large", failure);
        }
    }
}

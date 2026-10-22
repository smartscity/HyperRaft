package io.hyperraft.control.leadership;

import java.time.Duration;

/**
 * Owns one attempt's local deadline and finite read-observation allowance.
 *
 * <p>The same original budget spans preparation and execute. A restart never
 * reconstructs a fresh sending budget from this diagnostic elapsed time.
 */
final class TransferBudget {
    private static final long RPC_MAX = Duration.ofSeconds(3).toNanos();
    private final long started = System.nanoTime();
    private final long advanceNanos;
    private final long totalNanos;
    private int observations;

    TransferBudget() {
        this(Duration.ofSeconds(20), Duration.ofSeconds(30));
    }

    TransferBudget(Duration advance, Duration total) {
        advanceNanos = advance.toNanos();
        totalNanos = total.toNanos();
        if (advanceNanos < 1 || totalNanos < advanceNanos
                || totalNanos > Duration.ofSeconds(30).toNanos()) {
            throw new IllegalArgumentException("transfer budget");
        }
    }

    synchronized void observe() {
        if (observations >= 20) {
            throw new TransferControlFailure(TransferReason.OBSERVATION_LIMIT);
        }
        observations++;
    }

    Duration rpcTimeout(boolean cleanup) {
        return Duration.ofNanos(Math.min(RPC_MAX, remaining(cleanup)));
    }

    long remaining(boolean cleanup) {
        long remaining = (cleanup ? totalNanos : advanceNanos) - elapsedNanos();
        if (remaining <= 0) {
            throw new TransferControlFailure(TransferReason.DEADLINE_EXCEEDED);
        }
        return remaining;
    }

    boolean advancing() {
        return elapsedNanos() < advanceNanos;
    }

    boolean live() {
        return elapsedNanos() < totalNanos;
    }

    long elapsedMillis() {
        return java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(elapsedNanos());
    }

    private long elapsedNanos() {
        return Math.max(0, System.nanoTime() - started);
    }
}

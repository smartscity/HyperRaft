package io.hyperraft.control.rebalance.plan;

import java.time.Duration;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

/**
 * Bounds one live worker's elapsed time, stalled stage and read observation count.
 *
 * <p>A new stage resets observation count, never the attempt deadline. Sleep
 * uses capped full jitter with a 200 ms sampling floor and remains interruptible.
 * Budgets cannot be reconstructed to authorize sends after process restart.
 */
public final class RebalanceReadBudget {
    private final long started = System.nanoTime();
    private final long totalNanos;
    private final long stallNanos;
    private final int maximumObservations;
    private long stageStarted = started;
    private int observations;

    public RebalanceReadBudget(Duration total, Duration stall, int maximumObservations) {
        totalNanos = total.toNanos();
        stallNanos = stall.toNanos();
        this.maximumObservations = maximumObservations;
        if (totalNanos < 1 || total.compareTo(Duration.ofDays(1)) > 0
                || stallNanos < 1 || stallNanos > totalNanos
                || maximumObservations < 1 || maximumObservations > 20) {
            throw new IllegalArgumentException("invalid read budget");
        }
    }

    public static RebalanceReadBudget preview() {
        return new RebalanceReadBudget(Duration.ofSeconds(30), Duration.ofSeconds(30), 20);
    }

    public Duration rpcTimeout() {
        return Duration.ofNanos(Math.min(TimeUnit.SECONDS.toNanos(3), remaining()));
    }

    public long remaining() {
        if (Thread.currentThread().isInterrupted()) {
            throw new RebalancePlanFailure(RebalancePlanFailure.Reason.CONTROL_STOPPED);
        }
        long now = System.nanoTime();
        long remaining = Math.min(totalNanos - (now - started), stallNanos - (now - stageStarted));
        if (remaining <= 0) {
            throw new RebalancePlanFailure(RebalancePlanFailure.Reason.BUDGET_EXHAUSTED);
        }
        return remaining;
    }

    public void observe() {
        remaining();
        if (observations >= maximumObservations) {
            throw new RebalancePlanFailure(RebalancePlanFailure.Reason.BUDGET_EXHAUSTED);
        }
        observations++;
    }

    public void nextStage() {
        remaining();
        stageStarted = System.nanoTime();
        observations = 0;
    }

    public void pause() {
        long ceiling = Math.min(2000, 100L << Math.min(observations, 5));
        long millis = Math.max(200, ThreadLocalRandom.current().nextLong(ceiling + 1));
        long nanos = Math.min(TimeUnit.MILLISECONDS.toNanos(millis), remaining());
        try {
            TimeUnit.NANOSECONDS.sleep(nanos);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new RebalancePlanFailure(RebalancePlanFailure.Reason.CONTROL_STOPPED);
        }
    }

    public long elapsedMillis() {
        return TimeUnit.NANOSECONDS.toMillis(Math.max(0, System.nanoTime() - started));
    }
}

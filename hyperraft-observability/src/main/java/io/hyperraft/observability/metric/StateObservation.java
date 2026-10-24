package io.hyperraft.observability.metric;

import io.hyperraft.observability.catalog.MetricId;

import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * Node totals for completed committed business apply calls.
 *
 * <p>The state stripe owns ordering and failure state. This port records only
 * after its delegate returns or throws and never changes that outcome.
 */
public final class StateObservation {
    private static final long SLOW_APPLY_NANOS = TimeUnit.MILLISECONDS.toNanos(50);
    private static final StateObservation DISABLED = new StateObservation(
            CounterHandle.DISABLED, CounterHandle.DISABLED,
            CounterHandle.DISABLED, HistogramHandle.DISABLED,
            HistogramHandle.DISABLED, HistogramHandle.DISABLED);

    private final CounterHandle applied;
    private final CounterHandle failed;
    private final CounterHandle slow;
    private final HistogramHandle duration;
    private final HistogramHandle batchSize;
    private final HistogramHandle queueWait;

    private StateObservation(CounterHandle applied, CounterHandle failed,
                             CounterHandle slow,
                             HistogramHandle duration,
                             HistogramHandle batchSize, HistogramHandle queueWait) {
        this.applied = applied;
        this.failed = failed;
        this.slow = slow;
        this.duration = duration;
        this.batchSize = batchSize;
        this.queueWait = queueWait;
    }

    public static StateObservation disabled() {
        return DISABLED;
    }

    public static StateObservation bind(ObservationRegistry registry) {
        return new StateObservation(
                registry.counter(MetricId.STATE_APPLIED_ENTRIES, Map.of()),
                registry.counter(MetricId.STATE_APPLY_FAILURES, Map.of("reason", "INTERNAL")),
                registry.counter(MetricId.STATE_SLOW_APPLY, Map.of()),
                registry.histogram(MetricId.STATE_APPLY_DURATION, Map.of()),
                registry.histogram(MetricId.STATE_APPLY_BATCH_SIZE, Map.of()),
                registry.histogram(MetricId.STATE_QUEUE_WAIT, Map.of()));
    }

    /**
     * Captures queue admission time only while observation is enabled.
     */
    public long queuedAt() {
        return this == DISABLED ? 0 : System.nanoTime();
    }

    /**
     * Records wait at execution start, independently of business callback time.
     */
    public void dequeued(long queuedAt) {
        if (this != DISABLED) {
            queueWait.record(Math.max(0, System.nanoTime() - queuedAt) / 1_000_000_000.0);
        }
    }

    public void completed(long elapsedNanos) {
        applied.increment();
        recordDuration(elapsedNanos);
    }

    public void failed(long elapsedNanos) {
        failed.increment();
        recordDuration(elapsedNanos);
    }

    /**
     * Records one nonempty State stripe drain's committed entry count.
     */
    public void batchApplied(int entries) {
        if (entries > 0) {
            batchSize.record(entries);
        }
    }

    private void recordDuration(long elapsedNanos) {
        duration.record(Math.max(0, elapsedNanos) / 1_000_000_000.0);
        if (elapsedNanos >= SLOW_APPLY_NANOS) {
            slow.increment();
        }
    }
}

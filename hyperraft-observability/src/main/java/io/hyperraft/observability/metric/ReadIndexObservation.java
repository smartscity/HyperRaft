package io.hyperraft.observability.metric;

import io.hyperraft.observability.catalog.MetricId;

import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Node-aggregated ReadIndex admission, completion, and quorum observations.
 *
 * <p>All groups share one instance so pending is a node total. Completion
 * callbacks never look up a meter or allocate a label. The coordinating
 * Runtime owner decides the typed result and retains all protocol semantics.
 */
public final class ReadIndexObservation {
    public enum Outcome {
        SUCCESS, TIMEOUT, BACKPRESSURE, NOT_LEADER, CANCELLED, FAILURE
    }

    private static final ReadIndexObservation DISABLED = new ReadIndexObservation(
            GaugeHandle.DISABLED, CounterHandle.DISABLED, CounterHandle.DISABLED,
            CounterHandle.DISABLED, CounterHandle.DISABLED, CounterHandle.DISABLED,
            CounterHandle.DISABLED, CounterHandle.DISABLED, CounterHandle.DISABLED,
            CounterHandle.DISABLED, CounterHandle.DISABLED, CounterHandle.DISABLED,
            HistogramHandle.DISABLED,
            HistogramHandle.DISABLED, HistogramHandle.DISABLED);

    private final AtomicLong pending = new AtomicLong();
    private final GaugeHandle pendingGauge;
    private final CounterHandle success;
    private final CounterHandle timeout;
    private final CounterHandle backpressure;
    private final CounterHandle notLeader;
    private final CounterHandle cancelled;
    private final CounterHandle failure;
    private final CounterHandle timeoutFailure;
    private final CounterHandle backpressureFailure;
    private final CounterHandle notLeaderFailure;
    private final CounterHandle internalFailure;
    private final CounterHandle batches;
    private final HistogramHandle batchSize;
    private final HistogramHandle quorumDuration;
    private final HistogramHandle applyWaitDuration;

    private ReadIndexObservation(
            GaugeHandle pendingGauge, CounterHandle success, CounterHandle timeout,
            CounterHandle backpressure, CounterHandle notLeader,
            CounterHandle cancelled, CounterHandle failure,
            CounterHandle timeoutFailure, CounterHandle backpressureFailure,
            CounterHandle notLeaderFailure, CounterHandle internalFailure,
            CounterHandle batches, HistogramHandle batchSize,
            HistogramHandle quorumDuration,
            HistogramHandle applyWaitDuration) {
        this.pendingGauge = pendingGauge;
        this.success = success;
        this.timeout = timeout;
        this.backpressure = backpressure;
        this.notLeader = notLeader;
        this.cancelled = cancelled;
        this.failure = failure;
        this.timeoutFailure = timeoutFailure;
        this.backpressureFailure = backpressureFailure;
        this.notLeaderFailure = notLeaderFailure;
        this.internalFailure = internalFailure;
        this.batches = batches;
        this.batchSize = batchSize;
        this.quorumDuration = quorumDuration;
        this.applyWaitDuration = applyWaitDuration;
    }

    public static ReadIndexObservation disabled() {
        return DISABLED;
    }

    public static ReadIndexObservation bind(ObservationRegistry registry) {
        return new ReadIndexObservation(
                registry.gauge(MetricId.READ_INDEX_PENDING, Map.of()),
                registry.counter(MetricId.READ_INDEX_REQUESTS, Map.of("result", "SUCCESS")),
                registry.counter(MetricId.READ_INDEX_REQUESTS, Map.of("result", "TIMEOUT")),
                registry.counter(MetricId.READ_INDEX_REQUESTS, Map.of("result", "BACKPRESSURE")),
                registry.counter(MetricId.READ_INDEX_REQUESTS, Map.of("result", "NOT_LEADER")),
                registry.counter(MetricId.READ_INDEX_REQUESTS, Map.of("result", "CANCELLED")),
                registry.counter(MetricId.READ_INDEX_REQUESTS, Map.of("result", "FAILURE")),
                registry.counter(MetricId.READ_INDEX_FAILURES, Map.of("reason", "TIMEOUT")),
                registry.counter(MetricId.READ_INDEX_FAILURES, Map.of("reason", "BACKPRESSURE")),
                registry.counter(MetricId.READ_INDEX_FAILURES, Map.of("reason", "NOT_LEADER")),
                registry.counter(MetricId.READ_INDEX_FAILURES, Map.of("reason", "INTERNAL")),
                registry.counter(MetricId.READ_INDEX_BATCHES, Map.of()),
                registry.histogram(MetricId.READ_INDEX_BATCH_SIZE, Map.of()),
                registry.histogram(MetricId.READ_INDEX_QUORUM_DURATION, Map.of()),
                registry.histogram(MetricId.READ_INDEX_APPLY_WAIT, Map.of()));
    }

    public void accepted() {
        if (this == DISABLED) {
            return;
        }
        pendingGauge.set(pending.incrementAndGet());
    }

    public void completed(Outcome outcome) {
        if (this == DISABLED) {
            return;
        }
        pendingGauge.set(pending.decrementAndGet());
        record(outcome);
    }

    public void rejected(Outcome outcome) {
        if (this == DISABLED) {
            return;
        }
        record(outcome);
    }

    public void batchStarted(int size) {
        if (this == DISABLED) {
            return;
        }
        batches.increment();
        batchSize.record(size);
    }

    public void quorumCompleted(long elapsedNanos) {
        if (this == DISABLED) {
            return;
        }
        quorumDuration.record(Math.max(0, elapsedNanos) / 1_000_000_000.0);
    }

    /**
     * Starts a local wait timer after a quorum-confirmed barrier is known.
     */
    public ApplyWait applyWaitStarted() {
        return new ApplyWait(System.nanoTime(), applyWaitDuration);
    }

    /**
     * Observation-only timer completed when the State owner reaches the barrier.
     */
    public record ApplyWait(long startedNanos, HistogramHandle duration) {
        public void completed() {
            duration.record(Math.max(0, System.nanoTime() - startedNanos)
                    / 1_000_000_000.0);
        }
    }

    private void record(Outcome outcome) {
        switch (outcome) {
            case SUCCESS -> success.increment();
            case TIMEOUT -> {
                timeout.increment();
                timeoutFailure.increment();
            }
            case BACKPRESSURE -> {
                backpressure.increment();
                backpressureFailure.increment();
            }
            case NOT_LEADER -> {
                notLeader.increment();
                notLeaderFailure.increment();
            }
            case CANCELLED -> cancelled.increment();
            case FAILURE -> {
                failure.increment();
                internalFailure.increment();
            }
        }
    }
}

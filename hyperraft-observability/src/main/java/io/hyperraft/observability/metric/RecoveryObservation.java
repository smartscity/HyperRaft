package io.hyperraft.observability.metric;

import io.hyperraft.observability.catalog.MetricId;

import java.util.Map;

/**
 * Prebound node totals for durable replay and recovery outcomes.
 *
 * <p>Replay counters include only successfully applied committed DATA entries;
 * a later recovery failure does not erase work already replayed.
 */
public final class RecoveryObservation {
    public enum Failure {
        STORAGE_IO, CORRUPTION, INTERNAL
    }

    private static final RecoveryObservation DISABLED = new RecoveryObservation(
            CounterHandle.DISABLED, CounterHandle.DISABLED,
            CounterHandle.DISABLED, CounterHandle.DISABLED,
            CounterHandle.DISABLED, CounterHandle.DISABLED,
            CounterHandle.DISABLED, CounterHandle.DISABLED,
            HistogramHandle.DISABLED);

    private final CounterHandle success;
    private final CounterHandle failure;
    private final CounterHandle replayedEntries;
    private final CounterHandle replayedBytes;
    private final CounterHandle storageFailure;
    private final CounterHandle corruptionFailure;
    private final CounterHandle internalFailure;
    private final CounterHandle logCorruption;
    private final HistogramHandle duration;

    private RecoveryObservation(CounterHandle success, CounterHandle failure,
                                CounterHandle replayedEntries, CounterHandle replayedBytes,
                                CounterHandle storageFailure, CounterHandle corruptionFailure,
                                CounterHandle internalFailure,
                                CounterHandle logCorruption,
                                HistogramHandle duration) {
        this.success = success;
        this.failure = failure;
        this.replayedEntries = replayedEntries;
        this.replayedBytes = replayedBytes;
        this.storageFailure = storageFailure;
        this.corruptionFailure = corruptionFailure;
        this.internalFailure = internalFailure;
        this.logCorruption = logCorruption;
        this.duration = duration;
    }

    public static RecoveryObservation disabled() {
        return DISABLED;
    }

    public static RecoveryObservation bind(ObservationRegistry registry) {
        return new RecoveryObservation(
                registry.counter(MetricId.RECOVERY_OPERATIONS, Map.of("result", "SUCCESS")),
                registry.counter(MetricId.RECOVERY_OPERATIONS, Map.of("result", "FAILURE")),
                registry.counter(MetricId.RECOVERY_REPLAYED_ENTRIES, Map.of()),
                registry.counter(MetricId.RECOVERY_REPLAYED_BYTES, Map.of()),
                registry.counter(MetricId.RECOVERY_FAILURES, Map.of("reason", "STORAGE_IO")),
                registry.counter(MetricId.RECOVERY_FAILURES, Map.of("reason", "CORRUPTION")),
                registry.counter(MetricId.RECOVERY_FAILURES, Map.of("reason", "INTERNAL")),
                registry.counter(MetricId.STORAGE_CORRUPTION,
                        Map.of("reason", "CORRUPTION")),
                registry.histogram(MetricId.RECOVERY_DURATION, Map.of()));
    }

    public void replayed(long payloadBytes) {
        replayedEntries.increment();
        replayedBytes.add(payloadBytes);
    }

    public void completed(long elapsedNanos) {
        success.increment();
        duration.record(Math.max(0, elapsedNanos) / 1_000_000_000.0);
    }

    public void failed(Failure reason, long elapsedNanos) {
        failure.increment();
        switch (reason) {
            case STORAGE_IO -> storageFailure.increment();
            case CORRUPTION -> corruptionFailure.increment();
            case INTERNAL -> internalFailure.increment();
        }
        duration.record(Math.max(0, elapsedNanos) / 1_000_000_000.0);
    }

    public void logCorrupted() {
        logCorruption.increment();
    }
}

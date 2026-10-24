package io.hyperraft.observability.metric;

import io.hyperraft.observability.catalog.MetricId;

import java.util.Map;

/**
 * Prebound node-level facts about segmented-log physical I/O.
 *
 * <p>Callers report only completed operations. This object does not own the
 * log, force policy, or durability boundary.
 */
public final class StorageIoObservation {
    private static final StorageIoObservation DISABLED = new StorageIoObservation(
            CounterHandle.DISABLED, CounterHandle.DISABLED,
            CounterHandle.DISABLED, CounterHandle.DISABLED,
            CounterHandle.DISABLED, CounterHandle.DISABLED,
            HistogramHandle.DISABLED, HistogramHandle.DISABLED);

    private final CounterHandle bytesWritten;
    private final CounterHandle forceCount;
    private final CounterHandle rotations;
    private final CounterHandle truncatedBytes;
    private final CounterHandle corruption;
    private final CounterHandle backpressure;
    private final HistogramHandle forceDuration;
    private final HistogramHandle queueWait;

    private StorageIoObservation(CounterHandle bytesWritten, CounterHandle forceCount,
                                 CounterHandle rotations, CounterHandle truncatedBytes,
                                 CounterHandle corruption, CounterHandle backpressure,
                                 HistogramHandle forceDuration, HistogramHandle queueWait) {
        this.bytesWritten = bytesWritten;
        this.forceCount = forceCount;
        this.rotations = rotations;
        this.truncatedBytes = truncatedBytes;
        this.corruption = corruption;
        this.backpressure = backpressure;
        this.forceDuration = forceDuration;
        this.queueWait = queueWait;
    }

    public static StorageIoObservation disabled() {
        return DISABLED;
    }

    public static StorageIoObservation bind(ObservationRegistry registry) {
        return new StorageIoObservation(
                registry.counter(MetricId.STORAGE_BYTES_WRITTEN, Map.of()),
                registry.counter(MetricId.STORAGE_FORCE, Map.of()),
                registry.counter(MetricId.STORAGE_ROTATION, Map.of()),
                registry.counter(MetricId.STORAGE_TRUNCATED_BYTES, Map.of()),
                registry.counter(MetricId.STORAGE_CORRUPTION,
                        Map.of("reason", "CORRUPTION")),
                registry.counter(MetricId.STORAGE_BACKPRESSURE, Map.of()),
                registry.histogram(MetricId.STORAGE_FORCE_DURATION, Map.of()),
                registry.histogram(MetricId.STORAGE_QUEUE_WAIT, Map.of()));
    }

    /**
     * Times accepted Replica I/O until its shared worker starts running it.
     *
     * <p>Rejected or never-started work contributes no sample. Disabled
     * observation returns the original command without a clock read or wrapper.
     * The delegate's failure is propagated unchanged.
     */
    public Runnable queued(Runnable operation) {
        if (this == DISABLED) {
            return operation;
        }
        long queued = System.nanoTime();
        return () -> {
            queueWait.record(Math.max(0, System.nanoTime() - queued) / 1_000_000_000.0);
            operation.run();
        };
    }

    public void forced(long durationNanos) {
        forceCount.increment();
        forceDuration.record(durationNanos / 1_000_000_000.0);
    }

    public void wrote(long bytes) {
        bytesWritten.add(bytes);
    }

    public void rotated() {
        rotations.increment();
    }

    public void truncated(long bytes) {
        truncatedBytes.add(bytes);
    }

    public void corrupted() {
        corruption.increment();
    }

    public void backpressured() {
        backpressure.increment();
    }
}

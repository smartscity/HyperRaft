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
            HistogramHandle.DISABLED);

    private final CounterHandle bytesWritten;
    private final CounterHandle forceCount;
    private final CounterHandle rotations;
    private final CounterHandle truncatedBytes;
    private final HistogramHandle forceDuration;

    private StorageIoObservation(CounterHandle bytesWritten, CounterHandle forceCount,
                                 CounterHandle rotations, CounterHandle truncatedBytes,
                                 HistogramHandle forceDuration) {
        this.bytesWritten = bytesWritten;
        this.forceCount = forceCount;
        this.rotations = rotations;
        this.truncatedBytes = truncatedBytes;
        this.forceDuration = forceDuration;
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
                registry.histogram(MetricId.STORAGE_FORCE_DURATION, Map.of()));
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
}

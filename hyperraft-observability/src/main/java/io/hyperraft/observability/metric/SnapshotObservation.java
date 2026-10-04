package io.hyperraft.observability.metric;

import io.hyperraft.observability.catalog.MetricId;

import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Node-aggregated completion observations for Snapshot capture and install.
 *
 * <p>Sizes describe the most recently completed local capture. A failed
 * capture never updates the size gauge or success counter.
 */
public final class SnapshotObservation {
    public enum Failure {
        STORAGE_IO, CORRUPTION, INTERNAL, UNAVAILABLE, SHUTDOWN
    }

    private static final SnapshotObservation DISABLED = new SnapshotObservation(
            new CaptureMeters(
                    CounterHandle.DISABLED, CounterHandle.DISABLED,
                    CounterHandle.DISABLED, CounterHandle.DISABLED,
                    CounterHandle.DISABLED, GaugeHandle.DISABLED,
                    HistogramHandle.DISABLED),
            new InstallMeters(
                    CounterHandle.DISABLED, CounterHandle.DISABLED,
                    CounterHandle.DISABLED, CounterHandle.DISABLED,
                    CounterHandle.DISABLED, CounterHandle.DISABLED,
                    HistogramHandle.DISABLED, CounterHandle.DISABLED));

    private record CaptureMeters(
            CounterHandle success, CounterHandle failure,
            CounterHandle storageFailure, CounterHandle corruptionFailure,
            CounterHandle internalFailure, GaugeHandle lastSize,
            HistogramHandle duration) {}

    private record InstallMeters(
            CounterHandle success, CounterHandle failure,
            CounterHandle storageFailure, CounterHandle internalFailure,
            CounterHandle unavailable, CounterHandle shutdown,
            HistogramHandle duration, CounterHandle transferBytes) {}

    private final CaptureMeters capture;
    private final InstallMeters install;

    private SnapshotObservation(CaptureMeters capture, InstallMeters install) {
        this.capture = capture;
        this.install = install;
    }

    public static SnapshotObservation disabled() {
        return DISABLED;
    }

    public static SnapshotObservation bind(ObservationRegistry registry) {
        return new SnapshotObservation(bindCapture(registry), bindInstall(registry));
    }

    private static CaptureMeters bindCapture(ObservationRegistry registry) {
        return new CaptureMeters(
                registry.counter(MetricId.SNAPSHOT_OPERATIONS,
                        Map.of("operation", "CAPTURE", "result", "SUCCESS")),
                registry.counter(MetricId.SNAPSHOT_OPERATIONS,
                        Map.of("operation", "CAPTURE", "result", "FAILURE")),
                registry.counter(MetricId.SNAPSHOT_FAILURES,
                        Map.of("operation", "CAPTURE", "reason", "STORAGE_IO")),
                registry.counter(MetricId.SNAPSHOT_FAILURES,
                        Map.of("operation", "CAPTURE", "reason", "CORRUPTION")),
                registry.counter(MetricId.SNAPSHOT_FAILURES,
                        Map.of("operation", "CAPTURE", "reason", "INTERNAL")),
                registry.gauge(MetricId.SNAPSHOT_SIZE, Map.of()),
                registry.histogram(MetricId.SNAPSHOT_OPERATION_DURATION,
                        Map.of("operation", "CAPTURE")));
    }

    private static InstallMeters bindInstall(ObservationRegistry registry) {
        return new InstallMeters(
                registry.counter(MetricId.SNAPSHOT_OPERATIONS,
                        Map.of("operation", "INSTALL", "result", "SUCCESS")),
                registry.counter(MetricId.SNAPSHOT_OPERATIONS,
                        Map.of("operation", "INSTALL", "result", "FAILURE")),
                registry.counter(MetricId.SNAPSHOT_FAILURES,
                        Map.of("operation", "INSTALL", "reason", "STORAGE_IO")),
                registry.counter(MetricId.SNAPSHOT_FAILURES,
                        Map.of("operation", "INSTALL", "reason", "INTERNAL")),
                registry.counter(MetricId.SNAPSHOT_FAILURES,
                        Map.of("operation", "INSTALL", "reason", "UNAVAILABLE")),
                registry.counter(MetricId.SNAPSHOT_FAILURES,
                        Map.of("operation", "INSTALL", "reason", "SHUTDOWN")),
                registry.histogram(MetricId.SNAPSHOT_OPERATION_DURATION,
                        Map.of("operation", "INSTALL")),
                registry.counter(MetricId.SNAPSHOT_TRANSFER_BYTES, Map.of()));
    }

    public void completed(long payloadBytes, long elapsedNanos) {
        capture.success().increment();
        capture.lastSize().set(payloadBytes);
        capture.duration().record(Math.max(0, elapsedNanos) / 1_000_000_000.0);
    }

    public void failed(Failure reason, long elapsedNanos) {
        capture.failure().increment();
        switch (reason) {
            case STORAGE_IO -> capture.storageFailure().increment();
            case CORRUPTION -> capture.corruptionFailure().increment();
            case INTERNAL, UNAVAILABLE, SHUTDOWN -> capture.internalFailure().increment();
        }
        capture.duration().record(Math.max(0, elapsedNanos) / 1_000_000_000.0);
    }

    /**
     * Starts one follower install measurement when the first chunk is admitted.
     */
    public InstallMeasurement beginInstall() {
        return this == DISABLED ? InstallMeasurement.DISABLED : new InstallMeasurement(this);
    }

    /**
     * One transfer's terminal result and successfully stored chunk bytes.
     *
     * <p>All methods are safe across the storage callback and Replica owner.
     * Closing an unfinished measurement records an unavailable install.
     */
    public static final class InstallMeasurement implements AutoCloseable {
        private static final InstallMeasurement DISABLED = new InstallMeasurement(null);
        private final SnapshotObservation owner;
        private final long startedNanos;
        private final AtomicBoolean terminal = new AtomicBoolean();

        private InstallMeasurement(SnapshotObservation owner) {
            this.owner = owner;
            startedNanos = owner == null ? 0 : System.nanoTime();
        }

        public void receivedBytes(long bytes) {
            if (owner != null && bytes > 0) {
                owner.install.transferBytes().add(bytes);
            }
        }

        public void completed() {
            if (owner != null && terminal.compareAndSet(false, true)) {
                owner.install.success().increment();
                owner.install.duration().record(elapsedSeconds());
            }
        }

        public void failed(Failure reason) {
            if (owner == null || !terminal.compareAndSet(false, true)) {
                return;
            }
            owner.install.failure().increment();
            switch (reason) {
                case STORAGE_IO -> owner.install.storageFailure().increment();
                case INTERNAL, CORRUPTION -> owner.install.internalFailure().increment();
                case UNAVAILABLE -> owner.install.unavailable().increment();
                case SHUTDOWN -> owner.install.shutdown().increment();
            }
            owner.install.duration().record(elapsedSeconds());
        }

        /**
         * Discards an install superseded by an already applied state.
         */
        public void alreadyApplied() {
            terminal.set(true);
        }

        @Override
        public void close() {
            failed(Failure.UNAVAILABLE);
        }

        private double elapsedSeconds() {
            return Math.max(0, System.nanoTime() - startedNanos) / 1_000_000_000.0;
        }
    }
}

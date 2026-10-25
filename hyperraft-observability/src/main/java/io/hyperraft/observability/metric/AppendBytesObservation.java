package io.hyperraft.observability.metric;

import io.hyperraft.observability.catalog.MetricId;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Node-aggregated logical append bytes with fixed queued/in-flight identities.
 *
 * <p>These are retained payload/envelope credits, not JVM allocation estimates.
 * One idempotent in-flight ticket survives caller cancellation until I/O exits.
 */
public final class AppendBytesObservation {
    private static final AppendBytesObservation DISABLED = new AppendBytesObservation(
            new Bytes(GaugeHandle.DISABLED, GaugeHandle.DISABLED),
            new Bytes(GaugeHandle.DISABLED, GaugeHandle.DISABLED));
    private static final Runnable NO_RELEASE = () -> {};
    private final Bytes queued;
    private final Bytes inflight;

    private AppendBytesObservation(Bytes queued, Bytes inflight) {
        this.queued = queued;
        this.inflight = inflight;
    }

    public static AppendBytesObservation disabled() {
        return DISABLED;
    }

    public static AppendBytesObservation bind(ObservationRegistry registry) {
        return new AppendBytesObservation(bind(registry, "QUEUED"), bind(registry, "INFLIGHT"));
    }

    private static Bytes bind(ObservationRegistry registry, String operation) {
        Map<String, String> labels = Map.of("operation", operation);
        return new Bytes(registry.gauge(MetricId.APPEND_BYTES, labels),
                registry.gauge(MetricId.APPEND_BYTES_HIGH_WATERMARK, labels));
    }

    public void queued(long change) {
        if (this != DISABLED) {
            queued.add(change);
        }
    }

    public Runnable pending(long bytes) {
        if (this == DISABLED) {
            return NO_RELEASE;
        }
        inflight.add(bytes);
        var released = new AtomicBoolean();
        return () -> {
            if (released.compareAndSet(false, true)) {
                inflight.add(-bytes);
            }
        };
    }

    private static final class Bytes {
        private final GaugeHandle currentGauge;
        private final GaugeHandle peakGauge;
        private long current;
        private long peak;

        Bytes(GaugeHandle currentGauge, GaugeHandle peakGauge) {
            this.currentGauge = currentGauge;
            this.peakGauge = peakGauge;
        }

        synchronized void add(long change) {
            current += change;
            peak = Math.max(peak, current);
            currentGauge.set(current);
            peakGauge.set(peak);
        }
    }
}

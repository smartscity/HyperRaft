package io.hyperraft.observability.metric;

import io.hyperraft.observability.catalog.MetricId;

import java.util.Map;
import java.util.Objects;

/**
 * Owns the eight bounded, published Group values and their meter lifecycle.
 *
 * <p>Closing unregisters all series. Updates after close are harmless and
 * never call protocol state.
 */
public final class GroupObservation implements AutoCloseable {
    private static final GroupObservation DISABLED = new GroupObservation(Map.of(), () -> {});

    private final Map<MetricId, GaugeHandle> gauges;
    private final Runnable close;

    GroupObservation(Map<MetricId, GaugeHandle> gauges, Runnable close) {
        this.gauges = Map.copyOf(gauges);
        this.close = Objects.requireNonNull(close, "close");
    }

    public static GroupObservation disabled() {
        return DISABLED;
    }

    /**
     * Publishes a catalog-declared Group value.
     *
     * @param id one of the eight Group gauge identities
     * @param value latest value
     */
    public void set(MetricId id, long value) {
        gauges.getOrDefault(id, GaugeHandle.DISABLED).set(value);
    }

    @Override
    public void close() {
        close.run();
    }
}

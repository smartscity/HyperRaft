package io.hyperraft.observability.metric;

import io.hyperraft.observability.catalog.MetricCatalog;
import io.hyperraft.observability.catalog.MetricDescriptor;
import io.hyperraft.observability.catalog.MetricId;
import io.hyperraft.observability.catalog.MetricKind;

import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;

/**
 * Translates sampled native cumulative values into Prometheus instruments.
 *
 * <p>Only counters actually reported by the Aeron adapter are registered.
 * Decreases are treated as driver counter resets. A failed sample leaves the
 * prior published state intact and never affects transport operation.
 */
public final class AeronCounterPublisher {
    private final ObservationRegistry registry;
    private final MetricCatalog catalog = MetricCatalog.load();
    private final Map<MetricId, CounterHandle> counters = new EnumMap<>(MetricId.class);
    private final Map<MetricId, GaugeHandle> gauges = new EnumMap<>(MetricId.class);
    private final Map<MetricId, Long> previous = new EnumMap<>(MetricId.class);

    public AeronCounterPublisher(ObservationRegistry registry) {
        this.registry = Objects.requireNonNull(registry, "registry");
    }

    /**
     * Samples one driver snapshot outside all Raft agents.
     */
    public synchronized void poll(AeronCounterSource source) {
        Objects.requireNonNull(source, "source");
        try {
            source.sample(this::publish);
        } catch (RuntimeException ignored) {
            // A disappearing driver or malformed counter must not affect Raft.
        }
    }

    private void publish(MetricId id, long value) {
        if (!id.name().startsWith("AERON_") || value < 0) {
            return;
        }
        MetricDescriptor descriptor = catalog.descriptor(id);
        if (descriptor.kind() == MetricKind.COUNTER) {
            long prior = previous.getOrDefault(id, 0L);
            long delta = value >= prior ? value - prior : value;
            counters.computeIfAbsent(id, key -> registry.counter(key, Map.of())).add(delta);
            previous.put(id, value);
        } else if (descriptor.kind() == MetricKind.GAUGE) {
            double sample = descriptor.unit().equals("seconds")
                    ? value / 1_000_000_000.0 : value;
            gauges.computeIfAbsent(id, key -> registry.gauge(key, Map.of())).set(sample);
        }
    }
}

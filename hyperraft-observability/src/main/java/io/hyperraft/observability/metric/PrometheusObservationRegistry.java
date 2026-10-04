package io.hyperraft.observability.metric;

import io.hyperraft.observability.catalog.MetricCatalog;
import io.hyperraft.observability.catalog.MetricDescriptor;
import io.hyperraft.observability.catalog.MetricId;
import io.hyperraft.observability.catalog.MetricKind;
import io.hyperraft.observability.catalog.MetricTier;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.DistributionSummary;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.Tag;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.binder.jvm.ClassLoaderMetrics;
import io.micrometer.core.instrument.binder.jvm.JvmGcMetrics;
import io.micrometer.core.instrument.binder.jvm.JvmMemoryMetrics;
import io.micrometer.core.instrument.binder.jvm.JvmThreadMetrics;
import io.micrometer.core.instrument.binder.system.ProcessorMetrics;
import io.micrometer.prometheusmetrics.PrometheusConfig;
import io.micrometer.prometheusmetrics.PrometheusMeterRegistry;

import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Micrometer adapter for the typed Metric Catalog.
 *
 * <p>All registration and Group lifecycle mutation happens outside protocol
 * event callbacks. Scrape reads only registry meters, including published
 * atomic Group values. Recording failures are isolated from Raft results.
 */
public final class PrometheusObservationRegistry implements ObservationRegistry {
    private final MetricCatalog catalog;
    private final PrometheusMeterRegistry registry;
    private final Map<MetricKey, GaugeHandle> nodeGauges = new HashMap<>();
    private final Map<String, GroupObservation> groups = new HashMap<>();
    private final CounterHandle droppedGroups;
    private final JvmGcMetrics gcBinder;
    private boolean closed;

    /**
     * Creates one node-local registry and binds optional standard JVM metrics.
     *
     * @param clusterId stable Cluster identity
     * @param nodeId stable Node identity
     * @param jvmMetrics whether to bind standard JVM meters
     */
    public PrometheusObservationRegistry(String clusterId, String nodeId, boolean jvmMetrics) {
        this.catalog = MetricCatalog.load();
        this.registry = new PrometheusMeterRegistry(PrometheusConfig.DEFAULT);
        List<Tag> resourceTags = List.of(
                Tag.of("cluster_id", Objects.requireNonNull(clusterId, "clusterId")),
                Tag.of("node_id", Objects.requireNonNull(nodeId, "nodeId")));
        if (clusterId.isBlank() || nodeId.isBlank()) {
            throw new IllegalArgumentException("Blank resource identity");
        }
        registry.config().commonTags(resourceTags);
        if (jvmMetrics) {
            new ClassLoaderMetrics().bindTo(registry);
            new JvmMemoryMetrics().bindTo(registry);
            gcBinder = new JvmGcMetrics();
            gcBinder.bindTo(registry);
            new JvmThreadMetrics().bindTo(registry);
            new ProcessorMetrics().bindTo(registry);
        } else {
            gcBinder = null;
        }
        droppedGroups = counter(MetricId.METRIC_SERIES_DROPPED, Map.of("reason", "CAPACITY"));
    }

    @Override
    public CounterHandle counter(MetricId id, Map<String, String> labels) {
        MetricDescriptor descriptor = require(id, MetricKind.COUNTER, MetricTier.NODE);
        Counter counter = Counter.builder(descriptor.name())
                .description(descriptor.help())
                .tags(tags(descriptor, labels))
                .register(registry);
        return amount -> {
            if (amount <= 0) {
                return;
            }
            try {
                counter.increment(amount);
            } catch (RuntimeException ignored) {
                // Telemetry must not change the protocol outcome.
            }
        };
    }

    @Override
    public synchronized GaugeHandle gauge(MetricId id, Map<String, String> labels) {
        MetricDescriptor descriptor = require(id, MetricKind.GAUGE, MetricTier.NODE);
        MetricKey key = new MetricKey(id, Map.copyOf(labels));
        GaugeHandle existing = nodeGauges.get(key);
        if (existing != null) {
            return existing;
        }
        AtomicLong value = new AtomicLong(Double.doubleToRawLongBits(0));
        Gauge.builder(descriptor.name(), value,
                        bits -> Double.longBitsToDouble(bits.get()))
                .description(descriptor.help())
                .strongReference(true)
                .tags(tags(descriptor, labels))
                .register(registry);
        GaugeHandle handle = sample -> value.set(Double.doubleToRawLongBits(sample));
        nodeGauges.put(key, handle);
        return handle;
    }

    @Override
    public HistogramHandle histogram(MetricId id, Map<String, String> labels) {
        MetricDescriptor descriptor = require(id, MetricKind.HISTOGRAM, MetricTier.NODE);
        List<Tag> tags = tags(descriptor, labels);
        double[] buckets = descriptor.buckets();
        if (descriptor.unit().equals("seconds")) {
            Duration[] boundaries = new Duration[buckets.length];
            for (int index = 0; index < buckets.length; index++) {
                boundaries[index] = Duration.ofNanos((long) (buckets[index] * 1_000_000_000));
            }
            Timer timer = Timer.builder(descriptor.name())
                    .description(descriptor.help())
                    .tags(tags)
                    .serviceLevelObjectives(boundaries)
                    .register(registry);
            return value -> {
                if (!Double.isFinite(value) || value < 0) {
                    return;
                }
                try {
                    timer.record((long) (value * 1_000_000_000), java.util.concurrent.TimeUnit.NANOSECONDS);
                } catch (RuntimeException ignored) {
                    // Telemetry must not change the protocol outcome.
                }
            };
        }
        DistributionSummary summary = DistributionSummary.builder(descriptor.name())
                .description(descriptor.help())
                .tags(tags)
                .serviceLevelObjectives(buckets)
                .register(registry);
        return value -> {
            if (!Double.isFinite(value) || value < 0) {
                return;
            }
            try {
                summary.record(value);
            } catch (RuntimeException ignored) {
                // Telemetry must not change the protocol outcome.
            }
        };
    }

    @Override
    public synchronized GroupObservation group(String groupId) {
        Objects.requireNonNull(groupId, "groupId");
        if (groupId.isBlank()) {
            throw new IllegalArgumentException("Blank Group identity");
        }
        if (closed) {
            throw new IllegalStateException("Observation registry closed");
        }
        if (groups.containsKey(groupId)) {
            throw new IllegalStateException("Group observation already registered: " + groupId);
        }
        if (groups.size() >= catalog.maxActiveGroups()) {
            droppedGroups.increment();
            return GroupObservation.disabled();
        }
        Map<MetricId, GaugeHandle> handles = new EnumMap<>(MetricId.class);
        List<Meter> meters = new ArrayList<>();
        for (MetricId id : MetricId.values()) {
            MetricDescriptor descriptor = catalog.descriptor(id);
            if (descriptor.tier() != MetricTier.GROUP) {
                continue;
            }
            AtomicLong value = new AtomicLong(Double.doubleToRawLongBits(0));
            Gauge meter = Gauge.builder(descriptor.name(), value,
                            bits -> Double.longBitsToDouble(bits.get()))
                    .description(descriptor.help())
                    .strongReference(true)
                    .tags(groupTags(groupId))
                    .register(registry);
            meters.add(meter);
            handles.put(id, sample -> value.set(Double.doubleToRawLongBits(sample)));
        }
        AtomicBoolean removed = new AtomicBoolean();
        GroupObservation group = new GroupObservation(handles, () -> {
            if (removed.compareAndSet(false, true)) {
                synchronized (PrometheusObservationRegistry.this) {
                    groups.remove(groupId);
                    meters.forEach(registry::remove);
                }
            }
        });
        groups.put(groupId, group);
        return group;
    }

    @Override
    public String scrape() {
        return registry.scrape();
    }

    @Override
    public synchronized void close() {
        if (closed) {
            return;
        }
        closed = true;
        List<GroupObservation> active = List.copyOf(groups.values());
        active.forEach(GroupObservation::close);
        if (gcBinder != null) {
            gcBinder.close();
        }
        registry.close();
    }

    private MetricDescriptor require(MetricId id, MetricKind kind, MetricTier tier) {
        MetricDescriptor descriptor = catalog.descriptor(id);
        if (descriptor.kind() != kind || descriptor.tier() != tier) {
            throw new IllegalArgumentException("Metric kind or scope mismatch: " + id);
        }
        return descriptor;
    }

    private List<Tag> tags(MetricDescriptor descriptor, Map<String, String> labels) {
        Objects.requireNonNull(labels, "labels");
        if (!labels.keySet().equals(java.util.Set.copyOf(descriptor.labels()))) {
            throw new IllegalArgumentException("Label schema mismatch: " + descriptor.id());
        }
        List<Tag> tags = new ArrayList<>();
        for (String key : descriptor.labels()) {
            String value = labels.get(key);
            catalog.validateLabel(key, value);
            tags.add(Tag.of(key, value));
        }
        return tags;
    }

    private List<Tag> groupTags(String groupId) {
        List<Tag> tags = new ArrayList<>();
        tags.add(Tag.of("group_id", groupId));
        return tags;
    }

    private record MetricKey(MetricId id, Map<String, String> labels) {}
}

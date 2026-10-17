package io.hyperraft.observability.metric;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.observability.catalog.MetricId;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Aggregates published segment inventory from locally opened durable logs.
 *
 * <p>Each hosted Group has one slot until withdrawal. Storage owners publish
 * after a completed mutation; scrape reads only atomic gauges and never
 * inspects a file or acquires a storage lock.
 *
 * <p>This aggregate's monitor owns slot membership, inventory, and publication
 * order. Its critical sections only update in-memory values and bound handles;
 * no storage operation or scrape runs under this monitor.
 */
public final class StorageSegmentObservation {
    private static final StorageSegmentObservation DISABLED = new StorageSegmentObservation(
            GaugeHandle.DISABLED, GaugeHandle.DISABLED);

    private final GaugeHandle segmentsGauge;
    private final GaugeHandle activeBytesGauge;
    private long segments;
    private long activeBytes;
    private final Map<GroupId, Slot> groups = new HashMap<>();

    private StorageSegmentObservation(GaugeHandle segmentsGauge,
                                      GaugeHandle activeBytesGauge) {
        this.segmentsGauge = segmentsGauge;
        this.activeBytesGauge = activeBytesGauge;
    }

    public static StorageSegmentObservation disabled() {
        return DISABLED;
    }

    public static StorageSegmentObservation bind(ObservationRegistry registry) {
        return new StorageSegmentObservation(
                registry.gauge(MetricId.STORAGE_SEGMENTS, Map.of()),
                registry.gauge(MetricId.STORAGE_ACTIVE_SEGMENT_BYTES, Map.of()));
    }

    /**
     * Returns the stable observation slot for one opened Group log.
     */
    public synchronized Slot group(GroupId groupId) {
        Objects.requireNonNull(groupId, "groupId");
        return groups.computeIfAbsent(groupId, ignored -> new Slot());
    }

    /**
     * Removes one withdrawn Group's inventory from the node aggregate.
     */
    public synchronized void unregister(GroupId groupId) {
        Objects.requireNonNull(groupId, "groupId");
        Slot removed = groups.remove(groupId);
        if (removed != null) {
            removed.close();
        }
    }

    /**
     * One Group's last completed segment inventory.
     */
    public final class Slot {
        private long count;
        private long bytes;
        private boolean active = true;

        private Slot() {
        }

        /**
         * Publishes completed inventory together with the node aggregate update.
         *
         * <p>Negative values and publications after withdrawal are ignored.
         */
        public void publish(int segmentCount, long activeSegmentBytes) {
            synchronized (StorageSegmentObservation.this) {
                if (!active || segmentCount < 0 || activeSegmentBytes < 0) {
                    return;
                }
                segments += segmentCount - count;
                activeBytes += activeSegmentBytes - bytes;
                count = segmentCount;
                bytes = activeSegmentBytes;
                segmentsGauge.set(segments);
                activeBytesGauge.set(activeBytes);
            }
        }

        private void close() {
            synchronized (StorageSegmentObservation.this) {
                if (!active) {
                    return;
                }
                active = false;
                segments -= count;
                activeBytes -= bytes;
                count = 0;
                bytes = 0;
                segmentsGauge.set(segments);
                activeBytesGauge.set(activeBytes);
            }
        }
    }
}

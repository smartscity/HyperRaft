package io.hyperraft.observability.metric;

import io.hyperraft.observability.catalog.MetricId;

import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Publishes fixed queue labels as bounded node totals across all Groups.
 *
 * <p>Each Replica owns a child slot per actual inbox queue. Dynamic Group
 * hosting changes the aggregate capacity without creating a Group label.
 */
public final class NodeQueueObservation {
    private final QueueFamily peers;
    private final QueueFamily appends;
    private final QueueFamily control;
    private final QueueFamily reads;
    private final QueueFamily peerOutbound;

    private NodeQueueObservation(ObservationRegistry registry) {
        peers = new QueueFamily(registry, "peer_ingress");
        appends = new QueueFamily(registry, "client_ingress");
        control = new QueueFamily(registry, "control");
        reads = new QueueFamily(registry, "read_pending");
        peerOutbound = new QueueFamily(registry, "peer_outbound");
    }

    public static NodeQueueObservation bind(ObservationRegistry registry) {
        return new NodeQueueObservation(registry);
    }

    /**
     * Registers capacities for one Group's real bounded inboxes.
     */
    public InboxObservation inbox(int peerCapacity, int appendCapacity,
                                  int changeCapacity, int transferCapacity) {
        return new InboxObservation(
                peers.slot(peerCapacity), appends.slot(appendCapacity),
                control.slot(changeCapacity), control.slot(transferCapacity));
    }

    /**
     * Registers one Replica's bounded ReadIndex ingress queue.
     */
    public QueueSlot readIngress(int capacity) {
        return reads.slot(capacity);
    }

    /**
     * Registers one Replica's deduplicated peer-send queue.
     */
    public QueueSlot peerOutbound(int capacity) {
        return peerOutbound.slot(capacity);
    }

    /**
     * Binds the fixed queue families for one Replica lifecycle.
     */
    public ReplicaQueueObservation replica(int readCapacity) {
        return new ReplicaQueueObservation(
                inbox(4096, 4096, 128, 32),
                readIngress(readCapacity),
                peerOutbound(1024));
    }

    private static final class QueueFamily {
        private final GaugeHandle depthGauge;
        private final GaugeHandle capacityGauge;
        private final GaugeHandle highWatermarkGauge;
        private final CounterHandle rejections;
        private final AtomicLong depth = new AtomicLong();
        private final AtomicLong capacity = new AtomicLong();
        private final AtomicLong highWatermark = new AtomicLong();

        private QueueFamily(ObservationRegistry registry, String name) {
            Map<String, String> label = Map.of("queue", name);
            depthGauge = registry.gauge(MetricId.RUNTIME_QUEUE_DEPTH, label);
            capacityGauge = registry.gauge(MetricId.RUNTIME_QUEUE_CAPACITY, label);
            highWatermarkGauge = registry.gauge(MetricId.RUNTIME_QUEUE_HIGH_WATERMARK, label);
            rejections = registry.counter(MetricId.RUNTIME_QUEUE_REJECTIONS, label);
        }

        private QueueSlot slot(int bound) {
            if (bound < 1) {
                throw new IllegalArgumentException("Queue capacity must be positive");
            }
            capacityGauge.set(capacity.addAndGet(bound));
            return new BoundSlot(this, bound);
        }

        private void admitted() {
            long current = depth.incrementAndGet();
            depthGauge.set(current);
            long peak = highWatermark.accumulateAndGet(current, Math::max);
            highWatermarkGauge.set(peak);
        }

        private void removed(long count) {
            depthGauge.set(depth.addAndGet(-count));
        }
    }

    private static final class BoundSlot implements QueueSlot {
        private final QueueFamily family;
        private final int bound;
        private final AtomicLong depth = new AtomicLong();
        private final AtomicBoolean closed = new AtomicBoolean();

        private BoundSlot(QueueFamily family, int bound) {
            this.family = family;
            this.bound = bound;
        }

        @Override
        public void admitted() {
            depth.incrementAndGet();
            family.admitted();
        }

        @Override
        public void drained() {
            cleared(1);
        }

        @Override
        public void cleared(long count) {
            if (count > 0) {
                depth.addAndGet(-count);
                family.removed(count);
            }
        }

        @Override
        public void rejected() {
            family.rejections.increment();
        }

        @Override
        public void close() {
            if (closed.compareAndSet(false, true)) {
                family.removed(depth.getAndSet(0));
                family.capacityGauge.set(family.capacity.addAndGet(-bound));
            }
        }
    }
}

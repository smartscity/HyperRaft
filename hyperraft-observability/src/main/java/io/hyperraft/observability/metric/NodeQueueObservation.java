package io.hyperraft.observability.metric;

import io.hyperraft.observability.catalog.MetricId;

import java.util.Map;

/**
 * Publishes fixed queue labels as bounded node totals across all Groups.
 *
 * <p>Each Replica owns a child slot per actual inbox queue. Dynamic Group
 * hosting changes the aggregate capacity without creating a Group label.
 * Each fixed queue family serializes slot lifecycle and aggregate publication
 * through its own monitor. These short updates only touch in-memory state and
 * bound handles; scrape reads atomic gauges without acquiring this monitor.
 */
public final class NodeQueueObservation {
    private final AppendBytesObservation bytes;
    private final HistogramHandle appendWait;
    private final QueueFamily peers;
    private final QueueFamily appends;
    private final QueueFamily control;
    private final QueueFamily reads;
    private final QueueFamily readBatches;
    private final QueueFamily peerOutbound;
    private final QueueFamily pendingWrites;
    private final QueueFamily pendingQueries;
    private final QueueFamily pendingAdmin;
    private final QueueFamily rpcOutbound;
    private final QueueFamily transportOutbound;

    private NodeQueueObservation(ObservationRegistry registry) {
        bytes = AppendBytesObservation.bind(registry);
        appendWait = registry.histogram(MetricId.APPEND_QUEUE_WAIT, Map.of());
        peers = new QueueFamily(registry, "peer_ingress");
        appends = new QueueFamily(registry, "client_ingress");
        control = new QueueFamily(registry, "control");
        reads = new QueueFamily(registry, "read_pending");
        readBatches = new QueueFamily(registry, "read_batch");
        peerOutbound = new QueueFamily(registry, "peer_outbound");
        pendingWrites = new QueueFamily(registry, "write_pending");
        pendingQueries = new QueueFamily(registry, "query_pending");
        pendingAdmin = new QueueFamily(registry, "admin_pending");
        rpcOutbound = new QueueFamily(registry, "rpc_outbound");
        transportOutbound = new QueueFamily(registry, "transport_outbound");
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
                control.slot(changeCapacity), control.slot(transferCapacity), appendWait, bytes);
    }

    /**
     * Registers one Replica's bounded ReadIndex ingress queue.
     */
    public QueueSlot readIngress(int capacity) {
        return reads.slot(capacity);
    }

    /**
     * Registers one Replica's bounded ReadIndex batch admission.
     */
    public QueueSlot readBatch(int capacity) {
        return readBatches.slot(capacity);
    }

    /**
     * Registers one Replica's deduplicated peer-send queue.
     */
    public QueueSlot peerOutbound(int capacity) {
        return peerOutbound.slot(capacity);
    }

    /**
     * Registers one Group's bounded pending write receipts.
     */
    public QueueSlot pendingWrites(int capacity) {
        return pendingWrites.slot(capacity);
    }

    /**
     * Registers one typed Group's bounded query processes.
     */
    public QueueSlot pendingQueries(int capacity) {
        return pendingQueries.slot(capacity);
    }

    /**
     * Registers the Server's bounded administration requests.
     */
    public QueueSlot pendingAdmin(int capacity) {
        return pendingAdmin.slot(capacity);
    }

    /**
     * Registers the Server RPC response queue.
     */
    public QueueSlot rpcOutbound(int capacity) {
        return rpcOutbound.slot(capacity);
    }

    /**
     * Registers the Aeron peer transport's outbound queue.
     */
    public QueueSlot transportOutbound(int capacity) {
        return transportOutbound.slot(capacity);
    }

    /**
     * Binds the fixed queue families for one Replica lifecycle.
     */
    public ReplicaQueueObservation replica(int readCapacity) {
        return new ReplicaQueueObservation(
                inbox(4096, 4096, 128, 32),
                readIngress(readCapacity),
                readBatch(readCapacity),
                peerOutbound(1024));
    }

    private static final class QueueFamily {
        private final GaugeHandle depthGauge;
        private final GaugeHandle capacityGauge;
        private final GaugeHandle highWatermarkGauge;
        private final CounterHandle rejections;
        private long depth;
        private long capacity;
        private long highWatermark;

        private QueueFamily(ObservationRegistry registry, String name) {
            Map<String, String> label = Map.of("queue", name);
            depthGauge = registry.gauge(MetricId.RUNTIME_QUEUE_DEPTH, label);
            capacityGauge = registry.gauge(MetricId.RUNTIME_QUEUE_CAPACITY, label);
            highWatermarkGauge = registry.gauge(MetricId.RUNTIME_QUEUE_HIGH_WATERMARK, label);
            rejections = registry.counter(MetricId.RUNTIME_QUEUE_REJECTIONS, label);
        }

        private synchronized QueueSlot slot(int bound) {
            if (bound < 1) {
                throw new IllegalArgumentException("Queue capacity must be positive");
            }
            capacity += bound;
            capacityGauge.set(capacity);
            return new BoundSlot(this, bound);
        }

        private void admitted() {
            depth++;
            highWatermark = Math.max(highWatermark, depth);
            depthGauge.set(depth);
            highWatermarkGauge.set(highWatermark);
        }

        private void removed(long count) {
            depth -= count;
            depthGauge.set(depth);
        }

        private void withdrawn(long remaining, int bound) {
            removed(remaining);
            capacity -= bound;
            capacityGauge.set(capacity);
        }
    }

    private static final class BoundSlot implements QueueSlot {
        private final QueueFamily family;
        private int bound;
        private long depth;
        private boolean closed;

        private BoundSlot(QueueFamily family, int bound) {
            this.family = family;
            this.bound = bound;
        }

        @Override
        public void capacity(int value) {
            synchronized (family) {
                if (value < 1 || value < depth) {
                    throw new IllegalArgumentException("queue bound below occupied depth");
                }
                if (!closed) {
                    family.capacity += value - bound;
                    bound = value;
                    family.capacityGauge.set(family.capacity);
                }
            }
        }

        @Override
        public void admitted() {
            synchronized (family) {
                if (closed) {
                    return;
                }
                depth++;
                family.admitted();
            }
        }

        @Override
        public void drained() {
            cleared(1);
        }

        @Override
        public void cleared(long count) {
            synchronized (family) {
                if (count > 0 && !closed) {
                    long removed = Math.min(count, depth);
                    depth -= removed;
                    family.removed(removed);
                }
            }
        }

        @Override
        public void rejected() {
            family.rejections.increment();
        }

        @Override
        public void close() {
            synchronized (family) {
                if (!closed) {
                    closed = true;
                    family.withdrawn(depth, bound);
                    depth = 0;
                }
            }
        }
    }
}

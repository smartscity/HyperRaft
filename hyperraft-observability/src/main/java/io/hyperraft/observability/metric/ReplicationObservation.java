package io.hyperraft.observability.metric;

import io.hyperraft.observability.catalog.MetricId;

import java.util.Map;

/**
 * Node-level replication send, receive, and backtrack observations.
 *
 * <p>Messages count protocol sends/receipts, not raw UDP datagrams. Entries
 * and payload bytes count outbound request contents. Aeron native counters
 * independently describe transport bytes and retransmission.
 */
public final class ReplicationObservation {
    private static final ReplicationObservation DISABLED = new ReplicationObservation(
            CounterHandle.DISABLED, CounterHandle.DISABLED,
            CounterHandle.DISABLED, CounterHandle.DISABLED,
            CounterHandle.DISABLED, CounterHandle.DISABLED,
            CounterHandle.DISABLED, CounterHandle.DISABLED,
            CounterHandle.DISABLED, HistogramHandle.DISABLED);

    private final CounterHandle outbound;
    private final CounterHandle inbound;
    private final CounterHandle outboundHeartbeats;
    private final CounterHandle inboundHeartbeats;
    private final CounterHandle entries;
    private final CounterHandle bytes;
    private final CounterHandle backtracks;
    private final CounterHandle snapshotFallback;
    private final CounterHandle failures;
    private final HistogramHandle batchEntries;

    private ReplicationObservation(CounterHandle outbound, CounterHandle inbound,
                                   CounterHandle outboundHeartbeats,
                                   CounterHandle inboundHeartbeats,
                                   CounterHandle entries, CounterHandle bytes,
                                   CounterHandle backtracks, CounterHandle snapshotFallback,
                                   CounterHandle failures,
                                   HistogramHandle batchEntries) {
        this.outbound = outbound;
        this.inbound = inbound;
        this.outboundHeartbeats = outboundHeartbeats;
        this.inboundHeartbeats = inboundHeartbeats;
        this.entries = entries;
        this.bytes = bytes;
        this.backtracks = backtracks;
        this.snapshotFallback = snapshotFallback;
        this.failures = failures;
        this.batchEntries = batchEntries;
    }

    public static ReplicationObservation disabled() {
        return DISABLED;
    }

    public static ReplicationObservation bind(ObservationRegistry registry) {
        return new ReplicationObservation(
                registry.counter(MetricId.REPLICATION_MESSAGES, Map.of("direction", "OUTBOUND")),
                registry.counter(MetricId.REPLICATION_MESSAGES, Map.of("direction", "INBOUND")),
                registry.counter(MetricId.RAFT_HEARTBEATS, Map.of("direction", "OUTBOUND")),
                registry.counter(MetricId.RAFT_HEARTBEATS, Map.of("direction", "INBOUND")),
                registry.counter(MetricId.REPLICATION_ENTRIES, Map.of()),
                registry.counter(MetricId.REPLICATION_BYTES, Map.of()),
                registry.counter(MetricId.REPLICATION_BACKTRACKS, Map.of()),
                registry.counter(MetricId.REPLICATION_SNAPSHOT_FALLBACK, Map.of()),
                registry.counter(MetricId.REPLICATION_FAILURES,
                        Map.of("reason", "LOG_CONFLICT")),
                registry.histogram(MetricId.REPLICATION_BATCH_ENTRIES, Map.of()));
    }

    public void sent(int count, long payloadBytes) {
        outbound.increment();
        if (count == 0) {
            outboundHeartbeats.increment();
        } else {
            entries.add(count);
            bytes.add(payloadBytes);
            batchEntries.record(count);
        }
    }

    public void received(int count) {
        inbound.increment();
        if (count == 0) {
            inboundHeartbeats.increment();
        }
    }

    public void backtracked() {
        backtracks.increment();
        failures.increment();
    }

    public void snapshotFallback() {
        snapshotFallback.increment();
    }
}

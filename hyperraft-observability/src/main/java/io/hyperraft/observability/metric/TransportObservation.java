package io.hyperraft.observability.metric;

import io.hyperraft.observability.catalog.MetricId;

import java.util.Map;

/**
 * Records completed peer transport activity using fixed, prebound labels.
 *
 * <p>Transport owns encoding, admission, and publication. This observer has no
 * authority over those decisions and performs no registration on the poll path.
 */
public final class TransportObservation {
    public enum Kind {
        VOTE,
        REPLICATION,
        SNAPSHOT
    }

    private static final TransportObservation DISABLED = new TransportObservation(
            null, null, CounterHandle.DISABLED, CounterHandle.DISABLED,
            CounterHandle.DISABLED, CounterHandle.DISABLED,
            CounterHandle.DISABLED, CounterHandle.DISABLED,
            CounterHandle.DISABLED, CounterHandle.DISABLED);

    private final CounterHandle[] inbound;
    private final CounterHandle[] outbound;
    private final CounterHandle inboundBytes;
    private final CounterHandle outboundBytes;
    private final CounterHandle inboundBackpressure;
    private final CounterHandle outboundBackpressure;
    private final CounterHandle outboundNotConnected;
    private final CounterHandle decodeFailures;
    private final CounterHandle adminSucceeded;
    private final CounterHandle adminFailed;

    private TransportObservation(CounterHandle[] inbound,
                                 CounterHandle[] outbound,
                                 CounterHandle inboundBytes,
                                 CounterHandle outboundBytes,
                                 CounterHandle inboundBackpressure,
                                 CounterHandle outboundBackpressure,
                                 CounterHandle outboundNotConnected,
                                 CounterHandle decodeFailures,
                                 CounterHandle adminSucceeded,
                                 CounterHandle adminFailed) {
        this.inbound = inbound;
        this.outbound = outbound;
        this.inboundBytes = inboundBytes;
        this.outboundBytes = outboundBytes;
        this.inboundBackpressure = inboundBackpressure;
        this.outboundBackpressure = outboundBackpressure;
        this.outboundNotConnected = outboundNotConnected;
        this.decodeFailures = decodeFailures;
        this.adminSucceeded = adminSucceeded;
        this.adminFailed = adminFailed;
    }

    public static TransportObservation disabled() {
        return DISABLED;
    }

    /**
     * Binds all possible peer transport dimensions before traffic starts.
     */
    public static TransportObservation bind(ObservationRegistry registry) {
        CounterHandle[] inbound = new CounterHandle[Kind.values().length];
        CounterHandle[] outbound = new CounterHandle[Kind.values().length];
        for (Kind kind : Kind.values()) {
            inbound[kind.ordinal()] = registry.counter(MetricId.TRANSPORT_MESSAGES,
                    Map.of("direction", "INBOUND", "message_type", kind.name()));
            outbound[kind.ordinal()] = registry.counter(MetricId.TRANSPORT_MESSAGES,
                    Map.of("direction", "OUTBOUND", "message_type", kind.name()));
        }
        return new TransportObservation(inbound, outbound,
                registry.counter(MetricId.TRANSPORT_BYTES, Map.of("direction", "INBOUND")),
                registry.counter(MetricId.TRANSPORT_BYTES, Map.of("direction", "OUTBOUND")),
                registry.counter(MetricId.TRANSPORT_BACKPRESSURE,
                        Map.of("direction", "INBOUND")),
                registry.counter(MetricId.TRANSPORT_BACKPRESSURE,
                        Map.of("direction", "OUTBOUND")),
                registry.counter(MetricId.TRANSPORT_NOT_CONNECTED,
                        Map.of("direction", "OUTBOUND")),
                registry.counter(MetricId.TRANSPORT_DECODE_FAILURES,
                        Map.of("message_type", "UNKNOWN")),
                registry.counter(MetricId.TRANSPORT_ADMIN_ACTION,
                        Map.of("result", "SUCCESS")),
                registry.counter(MetricId.TRANSPORT_ADMIN_ACTION,
                        Map.of("result", "FAILURE")));
    }

    public void inbound(Kind kind, int encodedBytes) {
        if (inbound != null) {
            inbound[kind.ordinal()].increment();
        }
        inboundBytes.add(encodedBytes);
    }

    public void outbound(Kind kind, int encodedBytes) {
        if (outbound != null) {
            outbound[kind.ordinal()].increment();
        }
        outboundBytes.add(encodedBytes);
    }

    public void inboundBackpressured() {
        inboundBackpressure.increment();
    }

    public void outboundBackpressured() {
        outboundBackpressure.increment();
    }

    public void outboundNotConnected() {
        outboundNotConnected.increment();
    }

    public void decodeFailed() {
        decodeFailures.increment();
    }

    public void adminCompleted(boolean success) {
        if (success) {
            adminSucceeded.increment();
        } else {
            adminFailed.increment();
        }
    }
}

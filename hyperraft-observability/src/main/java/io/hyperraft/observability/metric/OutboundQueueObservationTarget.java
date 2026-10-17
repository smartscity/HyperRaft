package io.hyperraft.observability.metric;

import java.util.function.IntFunction;

/**
 * Optional assembly boundary for a transport-owned bounded outbound queue.
 *
 * <p>The transport supplies its real configured capacity; the Server supplies
 * a prebound fixed-label queue slot before traffic starts.
 */
public interface OutboundQueueObservationTarget {
    void attachOutboundQueue(IntFunction<QueueSlot> observationFactory);
}

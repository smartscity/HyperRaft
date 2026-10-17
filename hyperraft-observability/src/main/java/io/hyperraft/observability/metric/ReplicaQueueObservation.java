package io.hyperraft.observability.metric;

import java.util.Objects;

/**
 * Owns the bounded queue observation slots for one hosted Replica.
 *
 * <p>The queue owners record their own admissions and drains. Closing this
 * composite removes the Replica's contribution to node-aggregated capacities
 * after the Replica has stopped accepting work.
 */
public record ReplicaQueueObservation(InboxObservation inbox,
                                      QueueSlot readIngress,
                                      QueueSlot readBatch,
                                      QueueSlot peerOutbound)
        implements AutoCloseable {
    private static final ReplicaQueueObservation DISABLED = new ReplicaQueueObservation(
            InboxObservation.disabled(), QueueSlot.DISABLED, QueueSlot.DISABLED,
            QueueSlot.DISABLED);

    public ReplicaQueueObservation {
        Objects.requireNonNull(inbox, "inbox");
        Objects.requireNonNull(readIngress, "readIngress");
        Objects.requireNonNull(readBatch, "readBatch");
        Objects.requireNonNull(peerOutbound, "peerOutbound");
    }

    public static ReplicaQueueObservation disabled() {
        return DISABLED;
    }

    @Override
    public void close() {
        inbox.close();
        readIngress.close();
        readBatch.close();
        peerOutbound.close();
    }
}

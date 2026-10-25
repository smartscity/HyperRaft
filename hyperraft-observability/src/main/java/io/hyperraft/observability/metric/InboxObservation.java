package io.hyperraft.observability.metric;

import java.util.Objects;

/**
 * Four queue contributions owned by one Replica inbox.
 */
public record InboxObservation(QueueSlot peers, QueueSlot appends,
                               QueueSlot changes, QueueSlot transfers, HistogramHandle appendWait,
                               AppendBytesObservation bytes)
        implements AutoCloseable {
    private static final InboxObservation DISABLED = new InboxObservation(
            QueueSlot.DISABLED, QueueSlot.DISABLED,
            QueueSlot.DISABLED, QueueSlot.DISABLED);

    public InboxObservation(QueueSlot peers, QueueSlot appends,
                            QueueSlot changes, QueueSlot transfers) {
        this(peers, appends, changes, transfers, HistogramHandle.DISABLED, AppendBytesObservation.disabled());
    }

    public InboxObservation {
        Objects.requireNonNull(bytes, "bytes");
        Objects.requireNonNull(appendWait, "appendWait");
        Objects.requireNonNull(peers, "peers");
        Objects.requireNonNull(appends, "appends");
        Objects.requireNonNull(changes, "changes");
        Objects.requireNonNull(transfers, "transfers");
    }

    public static InboxObservation disabled() {
        return DISABLED;
    }

    @Override
    public void close() {
        peers.close();
        appends.close();
        changes.close();
        transfers.close();
    }
}

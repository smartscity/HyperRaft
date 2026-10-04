package io.hyperraft.observability.metric;

import java.util.Objects;

/**
 * Four queue contributions owned by one Replica inbox.
 */
public record InboxObservation(QueueSlot peers, QueueSlot appends,
                               QueueSlot changes, QueueSlot transfers)
        implements AutoCloseable {
    private static final InboxObservation DISABLED = new InboxObservation(
            QueueSlot.DISABLED, QueueSlot.DISABLED,
            QueueSlot.DISABLED, QueueSlot.DISABLED);

    public InboxObservation {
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

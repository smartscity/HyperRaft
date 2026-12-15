package io.hyperraft.runtime.replica;

import io.hyperraft.transport.peer.PeerMessage;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * Binds the three inbox drain operations for one replica dispatcher.
 *
 * <p>Only method targets survive a turn. The inbox checks current protocol
 * eligibility for each head and transfers each accepted item exactly once.
 */
record InboxPolling(BooleanSupplier batch, BooleanSupplier acknowledgement, BooleanSupplier additional) {
    static InboxPolling select(ReplicaInbox inbox, ReplicaProtocol protocol) {
        if (inbox.leanPolling()) {
            return bound(inbox, protocol::receive, protocol::canObserveReplication,
                    protocol::append, protocol::change, protocol::transferLeadership);
        }
        return new InboxPolling(
                () -> inbox.drainBatch(protocol::receive, protocol::append,
                        protocol::change, protocol::transferLeadership),
                () -> inbox.drainAcknowledgement(protocol::canObserveReplication, protocol::receive),
                () -> inbox.drainAdditionalAcknowledgement(protocol::canObserveReplication, protocol::receive));
    }

    private static InboxPolling bound(ReplicaInbox inbox, Consumer<PeerMessage> peer,
                                      Predicate<PeerMessage> eligible, Consumer<List<ReplicaInbox.Append>> append,
                                      Consumer<ReplicaInbox.Change> change, Consumer<ReplicaInbox.Transfer> transfer) {
        return new InboxPolling(
                () -> inbox.drainBatch(peer, append, change, transfer),
                () -> inbox.drainAcknowledgement(eligible, peer),
                () -> inbox.drainAdditionalAcknowledgement(eligible, peer));
    }
}

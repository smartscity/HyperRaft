package io.hyperraft.runtime.replica;

import io.hyperraft.core.protocol.TicketedTimeoutNow;
import io.hyperraft.storage.election.ElectionMetadata;

/**
 * Groups election and Leader Transfer orchestration for the Replica facade.
 *
 * <p>Term and vote still belong exclusively to ReplicaElection; transfer
 * progress belongs to the dedicated source/target gates. This object owns no protocol
 * state of its own.
 */
final class LeadershipProtocol {
    private final ElectionFlow elections;
    private final ReplicaTransferFlow transfers;

    LeadershipProtocol(ElectionFlow elections, ReplicaTransferFlow transfers) {
        this.elections = elections;
        this.transfers = transfers;
    }

    void restore(ElectionMetadata metadata) {
        elections.restore(metadata);
        transfers.start();
    }

    long nextDeadlineNanos() {
        return Math.min(elections.nextDeadlineNanos(), transfers.nextDeadlineNanos());
    }

    boolean tick(long now) {
        return elections.tick(now);
    }

    boolean transferTick(long now) {
        return transfers.tick(now);
    }

    void onTimeoutNow(PeerRequest<TicketedTimeoutNow> request) {
        transfers.onTimeoutNow(request);
    }

    ReplicaTransfers requests() {
        return transfers.requests();
    }

    boolean governanceBlocked() {
        return transfers.blocked();
    }

    void stop(Throwable cause) {
        transfers.stop(cause);
    }

    java.util.Map<String, Long> transferBarriers() {
        return transfers.barriers();
    }
}

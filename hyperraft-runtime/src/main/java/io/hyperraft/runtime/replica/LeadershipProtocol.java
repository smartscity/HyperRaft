package io.hyperraft.runtime.replica;

import io.hyperraft.core.protocol.TimeoutNow;
import io.hyperraft.storage.election.ElectionMetadata;

/**
 * Groups election and Leader Transfer orchestration for the Replica facade.
 *
 * <p>Term and vote still belong exclusively to ReplicaElection; transfer
 * progress belongs to LeadershipTransferFlow. This object owns no protocol
 * state of its own.
 */
final class LeadershipProtocol {
    private final ElectionFlow elections;
    private final LeadershipTransferFlow transfers;

    LeadershipProtocol(ElectionFlow elections, LeadershipTransferFlow transfers) {
        this.elections = elections;
        this.transfers = transfers;
    }

    void restore(ElectionMetadata metadata) {
        elections.restore(metadata);
    }

    boolean tick(long now) {
        boolean transfer = transfers.tick(now);
        return elections.tick(now) || transfer;
    }

    void onTimeoutNow(PeerRequest<TimeoutNow> request) {
        elections.onTimeoutNow(request);
    }

    void transfer(ReplicaInbox.Transfer request) {
        transfers.transfer(request);
    }

    void stop(Throwable cause) {
        transfers.stop(cause);
    }

    java.util.Map<String, Long> transferBarriers() {
        return transfers.barriers();
    }
}

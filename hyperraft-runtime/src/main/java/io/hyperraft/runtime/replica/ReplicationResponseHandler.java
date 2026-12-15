package io.hyperraft.runtime.replica;

import io.hyperraft.consensus.leadership.ReplicaRole;
import io.hyperraft.core.protocol.ReplicationResult;
import io.hyperraft.core.protocol.InstallSnapshotResult;
import io.hyperraft.runtime.replica.election.ReplicaElection;
import io.hyperraft.storage.log.LogStorage;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

/**
 * Higher term takes precedence over both ReadIndex and replication
 * acknowledgement correlation.
 */
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
final class ReplicationResponseHandler {
    private final ReplicaElection election;
    private final RoleTransitionFlow transitions;
    private final ReplicaReads reads;
    private final LeaderReplicationFlow leader;
    private final LogStorage log;
    private final java.util.function.LongPredicate onIdle;
    private final java.util.function.LongPredicate afterCommit;

    void onResult(PeerRequest<ReplicationResult> reply) {
        if (reply.payload().term() > election.currentTerm()) {
            transitions.higherTerm(reply.payload().term(), () -> {});
            return;
        }
        if (election.role() != ReplicaRole.LEADER
                || reply.payload().term() != election.currentTerm()) {
            return;
        }
        if (!reads.onResult(reply, election.currentTerm(), log.commitIndex())) {
            leader.onResult(reply, onIdle, afterCommit);
        }
    }

    void onSnapshotResult(PeerRequest<InstallSnapshotResult> reply) {
        if (reply.payload().term() > election.currentTerm()) {
            transitions.higherTerm(reply.payload().term(), () -> {});
            return;
        }
        if (election.role() == ReplicaRole.LEADER
                && reply.payload().term() == election.currentTerm()) {
            leader.onSnapshotResult(reply);
        }
    }
}

package io.hyperraft.runtime.replica;

import io.hyperraft.consensus.leadership.ReplicaRole;
import io.hyperraft.runtime.replica.election.ReplicaElection;
import io.hyperraft.storage.log.LogStorage;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

/**
 * Joins ReadIndex admission to the current-term commit barrier without doing
 * business queries.
 */
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
final class ReplicaReadFlow {
    private final ReplicaReads reads;
    private final ReplicaElection election;
    private final LogStorage log;

    /**
     * Advances existing rounds before admitting at most one new read.
     *
     * <p>A newly admitted read can never join a frozen round. Both operations
     * leave the rest of the dispatcher turn available for protocol and write work.
     */
    boolean step(long now) {
        boolean worked = reads.tick(now, election, log);
        boolean admitted = reads.admitNext(now, election);
        return worked || admitted;
    }

    /**
     * Follower reads are rejected at admission. Previously accepted leader
     * work must have drained before the dispatcher can rely on peer events.
     * Check the actual election deadline without resetting it.
     */
    boolean quietFollower(long horizon) {
        return election.role() == ReplicaRole.FOLLOWER && election.phase() == null
                && !election.expired(horizon) && reads.quiescent();
    }

    ReplicaReads requests() {
        return reads;
    }
}

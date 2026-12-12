package io.hyperraft.runtime.replica;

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

    ReplicaReads requests() {
        return reads;
    }
}

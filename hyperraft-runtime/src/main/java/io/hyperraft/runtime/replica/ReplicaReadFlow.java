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
    record Progress(boolean worked, boolean admitted) {}

    private final ReplicaReads reads;
    private final ReplicaElection election;
    private final LogStorage log;

    Progress step(long now) {
        boolean worked = reads.tick(now, election, log);
        boolean admitted = reads.admitNext(now, election);
        return new Progress(worked || admitted, admitted);
    }

    long nextDeadlineNanos() {
        return reads.nextDeadlineNanos();
    }

    ReplicaReads requests() {
        return reads;
    }
}

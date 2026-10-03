package io.hyperraft.runtime.replica;

import io.hyperraft.storage.log.LogStorage;

/** Joins ReadIndex admission to the current-term commit barrier without doing business queries. */
final class ReplicaReadFlow {
    record Progress(boolean worked, boolean admitted) {
    }

    private final ReplicaReads reads;
    private final ReplicaElection election;
    private final LogStorage log;

    ReplicaReadFlow(ReplicaReads reads, ReplicaElection election, LogStorage log) {
        this.reads = reads;
        this.election = election;
        this.log = log;
    }

    Progress step(long now) {
        boolean worked = reads.tick(now, election, log);
        boolean admitted = reads.admitNext(now, election);
        return new Progress(worked || admitted, admitted);
    }

    ReplicaReads requests() {
        return reads;
    }
}

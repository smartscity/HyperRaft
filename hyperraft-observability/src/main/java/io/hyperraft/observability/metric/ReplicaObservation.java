package io.hyperraft.observability.metric;

import java.util.Objects;

/**
 * Cohesive observation port passed to one Replica at assembly.
 *
 * <p>Node-level handles are shared; the Group handle is owned by the Replica
 * and unregistered when that Replica stops.
 */
public record ReplicaObservation(GroupObservation group, RaftObservation raft,
                                 ReadIndexObservation reads,
                                 ReplicaQueueObservation queues,
                                 RecoveryObservation recovery,
                                 ReplicationObservation replication,
                                 SnapshotObservation snapshots,
                                 AgentObservation agent)
        implements AutoCloseable {
    private static final ReplicaObservation DISABLED = new ReplicaObservation(
            GroupObservation.disabled(), RaftObservation.disabled(),
            ReadIndexObservation.disabled(), ReplicaQueueObservation.disabled(),
            RecoveryObservation.disabled(), ReplicationObservation.disabled(),
            SnapshotObservation.disabled(), AgentObservation.disabled());

    public ReplicaObservation {
        Objects.requireNonNull(group, "group");
        Objects.requireNonNull(raft, "raft");
        Objects.requireNonNull(reads, "reads");
        Objects.requireNonNull(queues, "queues");
        Objects.requireNonNull(recovery, "recovery");
        Objects.requireNonNull(replication, "replication");
        Objects.requireNonNull(snapshots, "snapshots");
        Objects.requireNonNull(agent, "agent");
    }

    public static ReplicaObservation disabled() {
        return DISABLED;
    }

    @Override
    public void close() {
        group.close();
        queues.close();
    }
}

package io.hyperraft.control.rebalance;

import io.hyperraft.core.identity.NodeId;
import java.util.Objects;

/**
 * One ephemeral view of a Node's availability and Group replica.
 *
 * <p>The owning Replica Lifecycle and Leader replication session supply these
 * facts afresh for every reconciliation. This value never owns replication
 * progress or authorizes deletion by itself.
 */
public record ReplicaObservation(NodeId nodeId, boolean available, boolean hosted,
                                 long matchIndex, boolean cleanupSafe) {
    public ReplicaObservation {
        Objects.requireNonNull(nodeId, "nodeId");
        if (matchIndex < -1) {
            throw new IllegalArgumentException("matchIndex");
        }
        if (!hosted && cleanupSafe) {
            throw new IllegalArgumentException("absent Replica cannot be cleaned");
        }
    }
}

package io.hyperraft.replication.leader;

import io.hyperraft.core.identity.NodeId;

/**
 * Immutable peer position; acknowledgement is monotonic and rewind never
 * crosses matchIndex.
 */
public record ReplicationProgress(NodeId nodeId, long nextIndex, long matchIndex) {
    ReplicationProgress acknowledge(long index, long lastIndex) {
        return index < matchIndex || index > lastIndex
                ? this
                : new ReplicationProgress(nodeId, index + 1, index);
    }

    ReplicationProgress rewind(long conflictIndex) {
        long candidate = conflictIndex > 0 ? Math.min(nextIndex - 1, conflictIndex) : nextIndex - 1;
        long next = Math.max(matchIndex + 1, Math.max(1, candidate));
        return next < nextIndex ? new ReplicationProgress(nodeId, next, matchIndex) : this;
    }
}

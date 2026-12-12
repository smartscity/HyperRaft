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

    /**
     * Chooses the next prefix to prove after a correlated rejection.
     *
     * <p>A compacted follower may only retain a prefix ahead of this cursor.
     * Its hint can move the probe up to the local durable tail, including an
     * empty probe at that tail. Only a successful reply can change the match.
     */
    ReplicationProgress afterRejection(long conflictIndex, long boundaryIndex, long lastIndex) {
        if (conflictIndex > nextIndex && conflictIndex > boundaryIndex && conflictIndex - 1 <= lastIndex) {
            return new ReplicationProgress(nodeId, conflictIndex, matchIndex);
        }
        long candidate = conflictIndex > 0 ? Math.min(nextIndex - 1, conflictIndex) : nextIndex - 1;
        long next = Math.max(matchIndex + 1, Math.max(1, candidate));
        return next < nextIndex ? new ReplicationProgress(nodeId, next, matchIndex) : this;
    }
}

package io.hyperraft.runtime.replica;

import io.hyperraft.core.identity.NodeId;
import java.util.LinkedHashSet;
import java.util.Objects;

/**
 * Owns bounded, deduplicated peer send admission within one leadership epoch.
 *
 * <p>Only the Replica owner accesses this queue. Repeated heartbeats cannot
 * accumulate repeated peer work while one cold batch read is in flight.
 */
final class PeerSendQueue {
    private final int capacity;
    private final LinkedHashSet<NodeId> pending = new LinkedHashSet<>();

    PeerSendQueue(int capacity) {
        if (capacity < 1) {
            throw new IllegalArgumentException("invalid peer send capacity");
        }
        this.capacity = capacity;
    }

    void offer(NodeId peer) {
        Objects.requireNonNull(peer, "peer");
        if (pending.contains(peer)) {
            return;
        }
        if (pending.size() >= capacity) {
            throw new IllegalStateException("replication peer send queue full");
        }
        pending.add(peer);
    }

    NodeId poll() {
        if (pending.isEmpty()) {
            return null;
        }
        NodeId peer = pending.iterator().next();
        pending.remove(peer);
        return peer;
    }

    boolean isEmpty() {
        return pending.isEmpty();
    }

    void clear() {
        pending.clear();
    }
}

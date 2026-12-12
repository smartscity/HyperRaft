package io.hyperraft.runtime.replica;

import io.hyperraft.core.identity.NodeId;
import io.hyperraft.observability.metric.QueueSlot;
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
    private final QueueSlot observation;
    private boolean needsStorage;

    PeerSendQueue(int capacity) {
        this(capacity, QueueSlot.DISABLED);
    }

    PeerSendQueue(int capacity, QueueSlot observation) {
        if (capacity < 1) {
            throw new IllegalArgumentException("invalid peer send capacity");
        }
        this.capacity = capacity;
        this.observation = Objects.requireNonNull(observation, "observation");
    }

    void offer(NodeId peer) {
        Objects.requireNonNull(peer, "peer");
        if (pending.contains(peer)) {
            return;
        }
        if (pending.size() >= capacity) {
            observation.rejected();
            throw new IllegalStateException("replication peer send queue full");
        }
        pending.add(peer);
        observation.admitted();
    }

    /**
     * Retains a cold read or snapshot in the existing bounded queue. One service
     * turn at the next idle boundary is shared by all deferred peers.
     */
    void defer(NodeId peer) {
        offer(peer);
        needsStorage = true;
    }

    boolean needsStorage() {
        return needsStorage;
    }

    /**
     * Consumes one opportunity, never a second queue or a per-peer worker.
     */
    boolean claimStorageTurn() {
        boolean claimed = needsStorage;
        needsStorage = false;
        return claimed;
    }

    NodeId poll() {
        if (pending.isEmpty()) {
            return null;
        }
        NodeId peer = pending.iterator().next();
        pending.remove(peer);
        observation.drained();
        return peer;
    }

    int size() {
        return pending.size();
    }

    boolean isEmpty() {
        return pending.isEmpty();
    }

    void clear() {
        observation.cleared(pending.size());
        pending.clear();
        needsStorage = false;
    }
}

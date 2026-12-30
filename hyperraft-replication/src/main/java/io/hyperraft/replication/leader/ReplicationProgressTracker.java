package io.hyperraft.replication.leader;

import io.hyperraft.consensus.commit.Quorum;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.membership.model.GroupMembership;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Owns the active leader's peer set and monotonic progress transitions.
 */
final class ReplicationProgressTracker {
    private final Map<NodeId, ReplicationProgress> peers = new HashMap<>();

    void start(NodeId local, GroupMembership membership, long lastIndex) {
        peers.clear();
        reconfigure(local, membership, lastIndex);
    }

    /**
     * Preserves progress for retained peers and bounds sessions to the latest
     * effective voter and learner participants.
     */
    void reconfigure(NodeId local, GroupMembership membership, long lastIndex) {
        Set<NodeId> required = membership.configuration().participants();
        peers.keySet().removeIf(peer -> !required.contains(peer));
        for (NodeId peer : required) {
            if (!peer.equals(local)) {
                peers.putIfAbsent(peer, new ReplicationProgress(peer, lastIndex + 1, 0));
            }
        }
    }

    void stop() {
        peers.clear();
    }

    void advance(NodeId peer, long index, long lastIndex) {
        peers.put(peer, require(peer).acknowledge(index, lastIndex));
    }

    void reject(NodeId peer, long conflict, long boundaryIndex, long lastIndex) {
        peers.put(peer, require(peer).afterRejection(conflict, boundaryIndex, lastIndex));
    }

    /**
     * Probes the durable tail first, then searches the remaining match range.
     *
     * <p>Owned by the Leader dispatcher. Between a failed probe and the
     * greatest smaller peer match the acknowledged set is identical, so
     * every index in that interval fails the same Stable or Joint quorum.
     * A success below the tail only raises the lower bound. Scratch votes
     * live for one search and cannot survive a membership or term change.
     */
    long quorumIndex(GroupMembership membership, NodeId local, long committed, long tail) {
        if (committed >= tail) {
            return committed;
        }
        long low = committed;
        long high = tail;
        long index = tail;
        Set<NodeId> acknowledged = new HashSet<>();
        while (low < high) {
            acknowledged.clear();
            acknowledged.add(local);
            long smaller = low;
            for (var peer : peers.values()) {
                if (peer.matchIndex() >= index) {
                    acknowledged.add(peer.nodeId());
                } else {
                    smaller = Math.max(smaller, peer.matchIndex());
                }
            }
            if (Quorum.reached(membership, acknowledged)) {
                low = index;
            } else {
                high = smaller;
            }
            long distance = high - low;
            index = low + distance / 2 + distance % 2;
        }
        return low;
    }

    Map<NodeId, ReplicationProgress> snapshot() {
        return Map.copyOf(peers);
    }

    ReplicationProgress require(NodeId peer) {
        ReplicationProgress progress = peers.get(peer);
        if (progress == null) {
            throw new IllegalArgumentException("peer is not a replication participant: " + peer);
        }
        return progress;
    }
}

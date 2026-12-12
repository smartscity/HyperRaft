package io.hyperraft.replication.leader;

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

    Set<NodeId> replicated(long index, NodeId local) {
        Set<NodeId> replicated = new HashSet<>();
        replicated.add(local);
        peers.values().stream()
                .filter(peer -> peer.matchIndex() >= index)
                .map(ReplicationProgress::nodeId)
                .forEach(replicated::add);
        return replicated;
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

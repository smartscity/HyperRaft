package io.hyperraft.replication.leader;

import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.membership.model.Membership;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Owns the active leader's peer set and monotonic progress transitions.
 */
final class ReplicationProgressTracker {
    private final Map<NodeId, ReplicationProgress> peers = new HashMap<>();

    void start(NodeId local, Membership membership, long lastIndex) {
        peers.clear();
        for (var member : membership.currentMembers()) {
            NodeId peer = member.nodeId();
            if (!peer.equals(local)) {
                peers.put(peer, new ReplicationProgress(peer, lastIndex + 1, 0));
            }
        }
    }

    void stop() {
        peers.clear();
    }

    void advance(NodeId peer, long index, long lastIndex) {
        peers.put(peer, require(peer).acknowledge(index, lastIndex));
    }

    void rewind(NodeId peer, long conflict) {
        peers.put(peer, require(peer).rewind(conflict));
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
            throw new IllegalArgumentException("peer is not a follower voter: " + peer);
        }
        return progress;
    }
}

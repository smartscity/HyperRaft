package io.hyperraft.runtime.replica;

import io.hyperraft.core.identity.NodeId;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;

/**
 * Owns validated remote durable claims waiting for the Leader's local durability.
 *
 * <p>Only the Replica owner accesses this ledger. At most one claim per effective
 * peer is retained, without payloads; the session blocks further peer admission
 * until promotion. Epoch loss, peer removal and snapshot transitions discard it.
 */
final class PendingDurableAcknowledgements {
    private final Map<NodeId, Claim> claims = new HashMap<>();

    void retain(NodeId peer, long term, long requestId, long index) {
        if (!claims.containsKey(peer) && claims.size() >= 1024) {
            throw new IllegalStateException("durable acknowledgement capacity");
        }
        if (claims.putIfAbsent(peer, new Claim(term, requestId, index)) != null) {
            throw new IllegalStateException("peer already waiting for local durability");
        }
    }

    boolean contains(NodeId peer) {
        return claims.containsKey(peer);
    }

    boolean promote(long term, long durableIndex, BiConsumer<NodeId, Long> advance) {
        boolean promoted = false;
        var iterator = claims.entrySet().iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            Claim claim = entry.getValue();
            if (claim.term() != term) {
                iterator.remove();
            } else if (claim.index() <= durableIndex) {
                advance.accept(entry.getKey(), claim.index());
                iterator.remove();
                promoted = true;
            }
        }
        return promoted;
    }

    void retainPeers(Set<NodeId> peers) {
        claims.keySet().retainAll(peers);
    }

    void remove(NodeId peer) {
        claims.remove(peer);
    }

    void clear() {
        claims.clear();
    }

    private record Claim(long term, long requestId, long index) {}
}

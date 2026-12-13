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
 * until promotion. Two RPCs sharing one publication may already be in flight.
 * Their correlated, capped successes prove a contiguous prefix, so only the
 * largest claim is needed. Epoch loss, peer removal and snapshot transitions
 * discard it.
 */
final class PendingDurableAcknowledgements {
    private final Map<NodeId, Claim> claims = new HashMap<>();

    void retain(NodeId peer, long term, long requestId, long index) {
        var prior = claims.get(peer);
        if (prior != null) {
            if (prior.term() != term || prior.requestId() == requestId) {
                throw new IllegalStateException("inconsistent deferred acknowledgement identity");
            }
            if (index <= prior.index()) {
                return;
            }
        } else if (claims.size() >= 1024) {
            throw new IllegalStateException("durable acknowledgement capacity");
        }
        claims.put(peer, new Claim(term, requestId, index));
    }

    /**
     * Local publication can land between two replies. A second success that
     * already advanced the match retires any covered early claim immediately.
     */
    void discardCovered(NodeId peer, long term, long index) {
        var prior = claims.get(peer);
        if (prior != null && prior.term() == term && prior.index() <= index) {
            claims.remove(peer);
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

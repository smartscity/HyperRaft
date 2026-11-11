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
 * peer is retained without payloads. Sending uses the observed prefix immediately;
 * consensus matches use only its locally durable portion. Epoch loss, conflicts,
 * peer removal and snapshot transitions discard the claim.
 */
final class PendingDurableAcknowledgements {
    private final Map<NodeId, Claim> claims = new HashMap<>();

    void retain(NodeId peer, long term, long requestId, long index) {
        if (!claims.containsKey(peer) && claims.size() >= 1024) {
            throw new IllegalStateException("durable acknowledgement capacity");
        }
        Claim previous = claims.get(peer);
        if (previous != null && previous.term() != term) {
            throw new IllegalStateException("remote acknowledgement crossed an epoch");
        }
        if (previous == null || index > previous.index()) {
            claims.put(peer, new Claim(term, requestId, index,
                    previous == null ? 0 : previous.promoted()));
        }
    }

    boolean contains(NodeId peer) {
        return claims.containsKey(peer);
    }

    long nextIndex(NodeId peer, long confirmedNext) {
        Claim claim = claims.get(peer);
        return claim == null ? confirmedNext : Math.max(confirmedNext, claim.index() + 1);
    }

    boolean promote(long term, long durableIndex, BiConsumer<NodeId, Long> advance) {
        boolean promoted = false;
        var iterator = claims.entrySet().iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            Claim claim = entry.getValue();
            if (claim.term() != term) {
                iterator.remove();
            } else {
                long eligible = Math.min(claim.index(), durableIndex);
                if (eligible > claim.promoted()) {
                    advance.accept(entry.getKey(), eligible);
                    entry.setValue(new Claim(claim.term(), claim.requestId(), claim.index(), eligible));
                    promoted = true;
                }
                if (claim.index() <= durableIndex) {
                    iterator.remove();
                }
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

    private record Claim(long term, long requestId, long index, long promoted) {}
}

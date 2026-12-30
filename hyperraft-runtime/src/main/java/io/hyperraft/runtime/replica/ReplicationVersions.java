package io.hyperraft.runtime.replica;

import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.protocol.Replication;
import io.hyperraft.runtime.peer.RaftPeerCodec;
import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.BiConsumer;
import java.util.function.Function;

/**
 * Dispatcher-owned negotiation within a routed group. A challenge has no log
 * position or vote. Legacy dispatchers discard the unknown body version.
 * Disabled, absent, stale or unanswered capabilities always select v3.
 */
final class ReplicationVersions {
    private static final int MAGIC = 0x7f485204;
    private static final byte QUERY = 1;
    private static final byte ECHO = 2;
    private static final int SIZE = 21;
    private final Map<NodeId, Choice> choices = new HashMap<>();
    private final Set<NodeId> endpoints;
    private final BiConsumer<NodeId, byte[]> control;
    private final Function<Replication, byte[]> legacy;

    ReplicationVersions(Set<NodeId> endpoints, BiConsumer<NodeId, byte[]> control,
                        Function<Replication, byte[]> legacy) {
        this.endpoints = endpoints;
        this.control = control;
        this.legacy = legacy;
    }

    byte[] encode(NodeId peer, Replication request) {
        Choice choice = choices.get(peer);
        return choice != null && choice.accepted() && choice.term() == request.term()
                ? RaftPeerCodec.encodeRun(request) : legacy.apply(request);
    }

    /**
     * Offer the optional challenge only after normal messages have acquired
     * their slots. Under pressure lose the optimization, never the data credit.
     */
    void afterOffer(NodeId peer, long term) {
        Choice choice = choices.get(peer);
        if (endpoints.contains(peer) && (choice == null || choice.term() != term)) {
            var pending = new Choice(term, ThreadLocalRandom.current().nextLong(), false);
            choices.put(peer, pending);
            control.accept(peer, frame(QUERY, pending));
        }
    }

    /**
     * The caller has verified cluster, group, membership and the zero control ID.
     * Echoes never reach an election, read barrier, log or replication window.
     */
    void receive(NodeId source, byte[] payload) {
        if (payload.length != SIZE || !endpoints.contains(source)) {
            return;
        }
        var data = ByteBuffer.wrap(payload);
        if (data.getInt() != MAGIC) {
            return;
        }
        byte kind = data.get();
        Choice incoming = new Choice(data.getLong(), data.getLong(), false);
        if (incoming.term() < 0) {
            return;
        }
        if (kind == QUERY) {
            control.accept(source, frame(ECHO, incoming));
        } else if (kind == ECHO && incoming.equals(choices.get(source))) {
            choices.put(source, new Choice(incoming.term(), incoming.nonce(), true));
        }
    }

    private static byte[] frame(byte kind, Choice choice) {
        return ByteBuffer.allocate(SIZE).putInt(MAGIC).put(kind)
                .putLong(choice.term()).putLong(choice.nonce()).array();
    }

    void forget(NodeId peer) {
        choices.remove(peer);
    }

    void reset() {
        choices.clear();
    }

    private record Choice(long term, long nonce, boolean accepted) {}
}

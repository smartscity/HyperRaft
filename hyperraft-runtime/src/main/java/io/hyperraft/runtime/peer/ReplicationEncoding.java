package io.hyperraft.runtime.peer;

import io.hyperraft.core.log.LogEntry;
import io.hyperraft.core.protocol.Replication;
import io.hyperraft.transport.codec.ProtocolText;
import io.hyperraft.transport.peer.PayloadEncoding;
import io.hyperraft.transport.peer.PeerProtocolCodec;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Objects;

/**
 * Encodes the existing v3 Raft payload directly from immutable retained entries.
 *
 * <p>Construction validates the complete byte budget. The plan has no mutable
 * cursor or native resource and may be written repeatedly by publication owners.
 */
final class ReplicationEncoding implements PayloadEncoding {
    private final Replication replication;
    private final byte[] leader;
    private final int length;

    ReplicationEncoding(Replication replication) {
        this.replication = Objects.requireNonNull(replication, "replication");
        leader = ProtocolText.encode(replication.leaderId().value());
        int size = 1 + 8 * 4 + 4 * 2 + leader.length;
        for (LogEntry entry : replication.entries()) {
            if (entry.payloadLength() > RaftPeerCodec.MAX_ENTRY_BYTES) {
                throw new IllegalArgumentException("LogEntry payload too large");
            }
            size = Math.addExact(size, 8 * 2 + 1 + 4 + entry.payloadLength());
        }
        if (size > PeerProtocolCodec.MAX_PAYLOAD_BYTES) {
            throw new IllegalArgumentException("Replication payload too large");
        }
        length = size;
    }

    @Override
    public int length() {
        return length;
    }

    @Override
    public void writeTo(ByteBuffer destination) {
        if (destination.remaining() < length) {
            throw new IllegalArgumentException("Replication destination too small");
        }
        ByteOrder order = destination.order();
        try {
            destination.order(ByteOrder.BIG_ENDIAN);
            destination.put(RaftPeerCodec.REPLICATION_VERSION)
                    .putLong(replication.term()).putLong(replication.prevLogIndex())
                    .putLong(replication.prevLogTerm()).putLong(replication.leaderCommit());
            destination.putInt(leader.length).put(leader).putInt(replication.entries().size());
            for (LogEntry entry : replication.entries()) {
                destination.putLong(entry.index()).putLong(entry.term()).put((byte) switch (entry.kind()) {
                    case DATA -> 1;
                    case NO_OP -> 2;
                    case CONFIGURATION -> 3;
                }).putInt(entry.payloadLength());
                entry.copyPayloadTo(destination);
            }
        } finally {
            destination.order(order);
        }
    }
}

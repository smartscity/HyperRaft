package io.hyperraft.core.log;

import java.util.Arrays;
import java.util.Objects;
import java.nio.ByteBuffer;

/**
 * A Raft entry whose payload is opaque to the consensus layer.
 */
public record LogEntry(long index, long term, LogEntryKind kind, byte[] payload) {
    public LogEntry {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(payload, "payload");
        if (index < 1 || term < 1) {
            throw new IllegalArgumentException("entry index and term must be positive");
        }
        if (kind == LogEntryKind.NO_OP && payload.length != 0) {
            throw new IllegalArgumentException("NO_OP payload must be empty");
        }
        if (kind == LogEntryKind.CONFIGURATION && payload.length == 0) {
            throw new IllegalArgumentException("CONFIGURATION payload must not be empty");
        }
        payload = payload.clone();
    }

    public LogEntry(long index, long term, byte[] payload) {
        this(index, term, LogEntryKind.DATA, payload);
    }

    @Override
    public byte[] payload() {
        return payload.clone();
    }

    /**
     * Returns the payload length without copying the immutable entry bytes.
     */
    public int payloadLength() {
        return payload.length;
    }

    /**
     * Copies immutable payload bytes into caller-owned storage without an intermediate array.
     *
     * <p>Insufficient remaining space is rejected before mutation. Successful writes
     * advance the destination position by the payload length and preserve its order.
     * No reference to either the destination or the owned payload array escapes.
     */
    public void copyPayloadTo(ByteBuffer destination) {
        Objects.requireNonNull(destination, "destination");
        if (destination.remaining() < payload.length) {
            throw new IllegalArgumentException("LogEntry payload destination too small");
        }
        destination.put(payload);
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof LogEntry entry && index == entry.index
                && term == entry.term && kind == entry.kind
                && Arrays.equals(payload, entry.payload);
    }

    @Override
    public int hashCode() {
        return Objects.hash(index, term, kind, Arrays.hashCode(payload));
    }
}

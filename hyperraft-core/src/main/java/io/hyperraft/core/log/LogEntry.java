package io.hyperraft.core.log;

import java.util.Arrays;
import java.util.Objects;

/** A Raft entry whose payload is opaque to the consensus layer. */
public record LogEntry(long index, long term, byte[] payload) {
    public LogEntry {
        Objects.requireNonNull(payload, "payload");
        if (index < 1 || term < 1) {
            throw new IllegalArgumentException("entry index and term must be positive");
        }
        payload = payload.clone();
    }

    @Override
    public byte[] payload() {
        return payload.clone();
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof LogEntry entry && index == entry.index
                && term == entry.term && Arrays.equals(payload, entry.payload);
    }

    @Override
    public int hashCode() {
        return Objects.hash(index, term, Arrays.hashCode(payload));
    }
}

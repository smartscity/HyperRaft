package io.hyperraft.transport.aeron.config;

import io.hyperraft.transport.peer.TransportConfig;
import java.util.Objects;

public record AeronTransportConfig(
        String directory,
        int peerStreamId,
        int outboundCapacity,
        long sendTimeoutMillis,
        boolean embeddedDriver
) implements TransportConfig {
    public AeronTransportConfig {
        Objects.requireNonNull(directory, "directory");
        if (directory.isBlank() || peerStreamId < 1 || outboundCapacity < 1
                || sendTimeoutMillis < 1) {
            throw new IllegalArgumentException("invalid Aeron transport configuration");
        }
    }

    @Override
    public String provider() {
        return "aeron";
    }
}

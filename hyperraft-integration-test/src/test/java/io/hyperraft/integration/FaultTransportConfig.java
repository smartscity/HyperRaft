package io.hyperraft.integration;

import io.hyperraft.core.identity.NodeId;
import io.hyperraft.transport.aeron.config.AeronTransportConfig;
import io.hyperraft.transport.peer.TransportConfig;

/** Test-only transport configuration; the delegate remains the real Aeron transport. */
record FaultTransportConfig(
        NodeId node, AeronTransportConfig aeron, FaultNetwork network) implements TransportConfig {
    @Override
    public String provider() {
        return "fault-aeron";
    }
}

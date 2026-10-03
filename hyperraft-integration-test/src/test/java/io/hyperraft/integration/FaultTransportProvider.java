package io.hyperraft.integration;

import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.transport.aeron.spi.AeronTransportProvider;
import io.hyperraft.transport.peer.PeerTransport;
import io.hyperraft.transport.peer.PeerTransportProvider;

/** ServiceLoader entry used only by integration tests. */
public final class FaultTransportProvider implements PeerTransportProvider<FaultTransportConfig> {
    @Override
    public String name() {
        return "fault-aeron";
    }

    @Override
    public Class<FaultTransportConfig> configType() {
        return FaultTransportConfig.class;
    }

    @Override
    public PeerTransport create(Endpoint localEndpoint, FaultTransportConfig config) {
        PeerTransport aeron = new AeronTransportProvider().create(localEndpoint, config.aeron());
        return new FaultInjectingPeerTransport(config.node(), aeron, config.network());
    }
}

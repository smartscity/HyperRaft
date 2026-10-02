package io.hyperraft.transport.aeron.spi;

import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.transport.aeron.config.AeronTransportConfig;
import io.hyperraft.transport.aeron.peer.AeronPeerTransport;
import io.hyperraft.transport.peer.PeerTransport;
import io.hyperraft.transport.peer.PeerTransportProvider;

public final class AeronTransportProvider
        implements PeerTransportProvider<AeronTransportConfig> {
    @Override
    public String name() {
        return "aeron";
    }

    @Override
    public Class<AeronTransportConfig> configType() {
        return AeronTransportConfig.class;
    }

    @Override
    public PeerTransport create(Endpoint localEndpoint, AeronTransportConfig config) {
        return new AeronPeerTransport(localEndpoint, config);
    }
}

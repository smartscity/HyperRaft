package io.hyperraft.transport.peer;

import io.hyperraft.core.endpoint.Endpoint;

public interface PeerTransportProvider<C extends TransportConfig> {
    String name();

    Class<C> configType();

    PeerTransport create(Endpoint localEndpoint, C config);
}

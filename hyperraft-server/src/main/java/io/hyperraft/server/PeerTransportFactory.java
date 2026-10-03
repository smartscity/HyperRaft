package io.hyperraft.server;

import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.transport.peer.PeerTransport;
import io.hyperraft.transport.peer.PeerTransportProvider;
import io.hyperraft.transport.peer.TransportConfig;
import java.util.ServiceLoader;

/**
 * SPI selection and typed transport construction belong to the composition
 * root.
 */
final class PeerTransportFactory {
    private PeerTransportFactory() {
    }

    static PeerTransport create(Endpoint endpoint, TransportConfig config) {
        PeerTransportProvider<?> match = null;
        for (PeerTransportProvider<?> provider : ServiceLoader.load(PeerTransportProvider.class)) {
            if (provider.name().equals(config.provider())) {
                if (match != null) {
                    throw new IllegalStateException("duplicate transport provider: "
                            + config.provider());
                }
                match = provider;
            }
        }
        if (match == null) {
            throw new IllegalStateException("transport provider unavailable: "
                    + config.provider());
        }
        return createTyped(match, endpoint, config);
    }

    private static <C extends TransportConfig> PeerTransport createTyped(
            PeerTransportProvider<C> provider, Endpoint endpoint, TransportConfig config) {
        C typed = provider.configType().cast(config);
        return provider.create(endpoint, typed);
    }

}

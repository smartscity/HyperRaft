package io.hyperraft.transport.peer;

import io.hyperraft.core.endpoint.Endpoint;

import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executor;

public interface PeerTransport extends AutoCloseable {
    void start(PeerInbound inbound, Executor executor);

    CompletionStage<Void> send(Endpoint target, PeerMessage message);

    /**
     * Accepts an immutable prepared frame with the same completion semantics as {@link #send}.
     *
     * <p>Existing providers retain source compatibility through this materializing
     * adapter. Providers with caller-target storage may override it without changing
     * admission bounds, retry ownership or local-publication completion semantics.
     */
    default CompletionStage<Void> sendEncoded(Endpoint target, PeerProtocolCodec.Encoding encoding) {
        return send(target, encoding.toMessage());
    }

    @Override
    void close();
}

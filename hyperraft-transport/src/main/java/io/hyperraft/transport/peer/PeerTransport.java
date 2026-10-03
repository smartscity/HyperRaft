package io.hyperraft.transport.peer;

import io.hyperraft.core.endpoint.Endpoint;

import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executor;

public interface PeerTransport extends AutoCloseable {
    void start(PeerInbound inbound, Executor executor);

    CompletionStage<Void> send(Endpoint target, PeerMessage message);

    @Override
    void close();
}

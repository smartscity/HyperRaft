package io.hyperraft.server.rpc;

import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.transport.aeron.rpc.AeronWriteServer;
import io.hyperraft.transport.rpc.QueryResponse;
import io.hyperraft.transport.rpc.WriteResponse;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

/**
 * Sends client responses through the configured RPC transport.
 */
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
final class ClientResponses {
    private final AeronWriteServer transport;

    void write(Endpoint endpoint, WriteResponse response) {
        transport.send(endpoint, response);
    }

    void query(Endpoint endpoint, QueryResponse response) {
        transport.send(endpoint, response);
    }
}

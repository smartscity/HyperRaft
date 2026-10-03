package io.hyperraft.server;

import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.transport.aeron.rpc.AeronWriteServer;
import io.hyperraft.transport.rpc.WriteResponse;
import io.hyperraft.transport.rpc.QueryResponse;

/** Sends client responses through the configured RPC transport. */
final class ClientResponses {
    private final AeronWriteServer transport;

    ClientResponses(AeronWriteServer transport) {
        this.transport = transport;
    }

    void write(Endpoint endpoint, WriteResponse response) {
        transport.send(endpoint, response);
    }

    void query(Endpoint endpoint, QueryResponse response) {
        transport.send(endpoint, response);
    }
}

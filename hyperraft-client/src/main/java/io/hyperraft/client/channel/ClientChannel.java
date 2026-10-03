package io.hyperraft.client.channel;

import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.transport.rpc.QueryRequest;
import io.hyperraft.transport.rpc.WriteRequest;

import java.util.concurrent.CompletionStage;

/**
 * Client's existing typed RPC send boundary; normal completion proves local
 * offer only.
 */
public interface ClientChannel {
    Endpoint replyEndpoint();

    CompletionStage<Void> send(Endpoint endpoint, WriteRequest request, long deadline);

    CompletionStage<Void> send(Endpoint endpoint, QueryRequest request, long deadline);
}

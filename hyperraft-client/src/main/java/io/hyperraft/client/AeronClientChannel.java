package io.hyperraft.client;

import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.transport.aeron.rpc.AeronWriteClient;
import io.hyperraft.transport.rpc.QueryRequest;
import io.hyperraft.transport.rpc.QueryResponse;
import io.hyperraft.transport.rpc.WriteRequest;
import io.hyperraft.transport.rpc.WriteResponse;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutorService;
import java.util.function.Consumer;

final class AeronClientChannel implements ClientChannel, AutoCloseable {
    private final AeronWriteClient transport;

    AeronClientChannel(AeronWriteClient transport) {
        this.transport = transport;
    }

    void start(Consumer<WriteResponse> writes, Consumer<QueryResponse> queries,
               Runnable tick, Runnable failed, ExecutorService executor) {
        transport.start(writes, queries, tick, failed, executor);
    }

    @Override
    public Endpoint replyEndpoint() {
        return transport.replyEndpoint();
    }

    @Override
    public CompletionStage<Void> send(Endpoint target, WriteRequest request, long deadline) {
        return transport.send(target, request, deadline);
    }

    @Override
    public CompletionStage<Void> send(Endpoint target, QueryRequest request, long deadline) {
        return transport.send(target, request, deadline);
    }

    @Override
    public void close() {
        transport.close();
    }
}

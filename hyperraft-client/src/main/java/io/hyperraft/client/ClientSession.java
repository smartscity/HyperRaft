package io.hyperraft.client;

import io.hyperraft.core.endpoint.Endpoint;
import java.util.concurrent.atomic.AtomicBoolean;

/** Owns shared transport/poller lifecycle and closes both request admission lanes. */
final class ClientSession implements AutoCloseable {
    private final AeronClientChannel channel;
    private final ClientResources resources;
    private final ClientRequests<WriteExchange> writes;
    private final ClientRequests<QueryExchange<?>> reads;
    private final AtomicBoolean closed = new AtomicBoolean();

    ClientSession(AeronClientChannel channel, ClientResources resources,
                  ClientRequests<WriteExchange> writes, ClientRequests<QueryExchange<?>> reads) {
        this.channel = channel;
        this.resources = resources;
        this.writes = writes;
        this.reads = reads;
    }

    void start(ClientWrites writeResponses, ClientQueries readResponses) {
        try {
            channel.start(writeResponses::response, readResponses::response,
                    this::tick, this::transportFailed, resources.executor());
        } catch (RuntimeException failure) {
            close();
            throw failure;
        }
    }

    private void tick() {
        long now = System.nanoTime();
        writes.expire(now);
        reads.expire(now);
    }

    private void transportFailed() {
        writes.failAll();
        reads.failAll();
    }

    int inflight() {
        return writes.size() + reads.size();
    }

    Endpoint replyEndpoint() {
        return channel.replyEndpoint();
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        writes.quiesce();
        reads.quiesce();
        try {
            channel.close();
        } finally {
            transportFailed();
            resources.close();
        }
    }
}

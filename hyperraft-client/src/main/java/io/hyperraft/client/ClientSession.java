package io.hyperraft.client;

import io.hyperraft.client.channel.AeronClientChannel;
import io.hyperraft.client.request.ClientOperations;
import io.hyperraft.client.request.ClientResultDelivery;
import io.hyperraft.core.endpoint.Endpoint;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Owns shared transport/poller lifecycle and closes both request admission
 * lanes.
 */
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
final class ClientSession implements AutoCloseable {
    private final AeronClientChannel channel;
    private final ClientResources resources;
    private final ClientOperations operations;
    private final AtomicBoolean closed = new AtomicBoolean();

    void start() {
        try {
            channel.start(
                    operations::response,
                    operations::response,
                    this::tick,
                    this::transportFailed,
                    resources.executor());
        } catch (RuntimeException failure) {
            close();
            throw failure;
        }
    }

    private void tick() {
        long now = System.nanoTime();
        operations.expire(now);
    }

    private void transportFailed() {
        operations.failAll();
    }

    ClientResultDelivery results() {
        return resources.results();
    }

    int inflight() {
        return operations.inflight();
    }

    Endpoint replyEndpoint() {
        return channel.replyEndpoint();
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        operations.quiesce();
        try {
            channel.close();
        } finally {
            transportFailed();
            resources.close();
        }
    }
}

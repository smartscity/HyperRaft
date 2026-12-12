package io.hyperraft.client;

import io.hyperraft.client.request.ClientResultDelivery;
import io.hyperraft.tools.concurrent.BoundedExecutorFactory;
import io.hyperraft.tools.concurrent.ExecutorSpec;
import io.hyperraft.tools.concurrent.ManagedExecutor;
import io.hyperraft.tools.concurrent.ShutdownPolicy;

import java.util.concurrent.ExecutorService;

/**
 * Owns the shared RPC poller and bounded application result workers.
 */
final class ClientResources implements AutoCloseable {
    private final ManagedExecutor poller =
            BoundedExecutorFactory.INSTANCE.create(
                    new ExecutorSpec(
                            "hyperraft-client-write-rpc",
                            1,
                            1,
                            ShutdownPolicy.INTERRUPT_AFTER_TIMEOUT));

    private final ClientResultDelivery results;

    ClientResources(int writes, int reads) {
        results = new ClientResultDelivery((long) writes + reads);
    }

    ClientResultDelivery results() {
        return results;
    }

    ExecutorService executor() {
        return poller.executor();
    }

    @Override
    public void close() {
        try {
            poller.close();
        } finally {
            results.close();
        }
    }
}

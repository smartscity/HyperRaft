package io.hyperraft.client;

import io.hyperraft.tools.concurrent.BoundedExecutorFactory;
import io.hyperraft.tools.concurrent.ExecutorSpec;
import io.hyperraft.tools.concurrent.ManagedExecutor;
import io.hyperraft.tools.concurrent.ShutdownPolicy;

import java.util.concurrent.ExecutorService;

/**
 * Client ownership of its shared RPC poller; construction and shutdown use the
 * common factory.
 */
final class ClientResources implements AutoCloseable {
    private final ManagedExecutor poller =
            BoundedExecutorFactory.INSTANCE.create(
                    new ExecutorSpec(
                            "hyperraft-client-write-rpc",
                            1,
                            1,
                            ShutdownPolicy.INTERRUPT_AFTER_TIMEOUT));

    ExecutorService executor() {
        return poller.executor();
    }

    @Override
    public void close() {
        poller.close();
    }
}

package io.hyperraft.server.config;

import io.hyperraft.core.identity.NodeId;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** Server-wide threads are shared by transport, serial Replica execution, and storage I/O. */
public final class ServerResources implements AutoCloseable {
    private final ThreadPoolExecutor executor;

    public ServerResources(NodeId nodeId) {
        AtomicInteger sequence = new AtomicInteger();
        executor = new ThreadPoolExecutor(3, 3, 0, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(4096), task -> {
                    Thread thread = new Thread(task,
                            "hyperraft-" + nodeId.value() + "-" + sequence.incrementAndGet());
                    thread.setDaemon(false);
                    return thread;
                }, new ThreadPoolExecutor.AbortPolicy());
    }

    public ExecutorService executor() {
        return executor;
    }

    @Override
    public void close() {
        executor.shutdown();
        try {
            if (!executor.awaitTermination(5, TimeUnit.SECONDS)) {
                executor.shutdownNow();
                executor.awaitTermination(5, TimeUnit.SECONDS);
            }
        } catch (InterruptedException exception) {
            executor.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }
}

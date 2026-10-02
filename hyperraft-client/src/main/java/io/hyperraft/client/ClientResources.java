package io.hyperraft.client;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** Owns the Client's single bounded Aeron poll execution unit. */
final class ClientResources implements AutoCloseable {
    private volatile Thread pollThread;
    private final ThreadPoolExecutor poller = new ThreadPoolExecutor(1, 1, 0,
            TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(1), task -> {
                Thread thread = new Thread(task, "hyperraft-client-write-rpc");
                thread.setDaemon(false);
                pollThread = thread;
                return thread;
            }, new ThreadPoolExecutor.AbortPolicy());

    ExecutorService executor() {
        return poller;
    }

    @Override
    public void close() {
        poller.shutdown();
        if (Thread.currentThread() == pollThread) return;
        try {
            if (!poller.awaitTermination(5, TimeUnit.SECONDS)) {
                poller.shutdownNow();
                poller.awaitTermination(5, TimeUnit.SECONDS);
            }
        } catch (InterruptedException exception) {
            poller.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }
}

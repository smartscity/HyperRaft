package io.hyperraft.tools.concurrent;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

import java.util.concurrent.ExecutorService;

/**
 * Owns a single pool; a worker may close its own lane without waiting for
 * itself.
 */
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public final class ManagedExecutor implements AutoCloseable {
    private final ExecutorService executor;
    private final ShutdownPolicy shutdown;
    private final ThreadLocal<Boolean> worker;

    public ExecutorService executor() {
        return executor;
    }

    @Override
    public void close() {
        executor.shutdown();
        if (!Boolean.TRUE.equals(worker.get())) {
            shutdown.finish(executor);
        }
    }
}

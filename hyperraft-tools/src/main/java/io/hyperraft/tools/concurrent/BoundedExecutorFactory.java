package io.hyperraft.tools.concurrent;

import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Central default for all framework-owned pools: named non-daemon workers and
 * rejection.
 */
public final class BoundedExecutorFactory extends ExecutorFactory {
    public static final BoundedExecutorFactory INSTANCE = new BoundedExecutorFactory();

    private BoundedExecutorFactory() {}

    @Override
    protected ThreadFactory threadFactory(ExecutorSpec specification) {
        AtomicInteger sequence = new AtomicInteger();
        return task -> {
            Thread thread =
                    new Thread(task, specification.name() + "-" + sequence.incrementAndGet());
            thread.setDaemon(false);
            return thread;
        };
    }
}

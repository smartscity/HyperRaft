package io.hyperraft.benchmark;

import io.hyperraft.tools.concurrent.ExecutorFactory;
import io.hyperraft.tools.concurrent.ExecutorSpec;
import io.hyperraft.tools.concurrent.ManagedExecutor;
import io.hyperraft.tools.concurrent.ShutdownPolicy;
import java.util.concurrent.RejectedExecutionHandler;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Creates shared bounded RPC workers that never run blocking waits on native I/O.
 */
final class JraftBenchmarkWorkers extends ExecutorFactory {
    static ManagedExecutor open(String name) {
        return new JraftBenchmarkWorkers().create(new ExecutorSpec(name, 4, 256,
                ShutdownPolicy.INTERRUPT_AFTER_TIMEOUT));
    }

    @Override
    protected ThreadFactory threadFactory(ExecutorSpec specification) {
        AtomicInteger sequence = new AtomicInteger();
        return task -> new Thread(task, specification.name() + "-" + sequence.incrementAndGet());
    }

    @Override
    protected RejectedExecutionHandler rejectionPolicy() {
        return new ThreadPoolExecutor.AbortPolicy();
    }
}

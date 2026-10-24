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
 * Creates bounded workload lanes through the shared executor template.
 *
 * <p>Caller-runs admission includes producer delay in open-loop latency.
 * Rejection after shutdown is explicit, preventing silent loss of work.
 */
final class BenchmarkExecutors extends ExecutorFactory {
    private static final BenchmarkExecutors INSTANCE = new BenchmarkExecutors();

    static ManagedExecutor create(String name, int threads, int capacity) {
        return INSTANCE.create(new ExecutorSpec(name, threads, capacity,
                ShutdownPolicy.INTERRUPT_AFTER_TIMEOUT));
    }

    @Override
    protected ThreadFactory threadFactory(ExecutorSpec specification) {
        AtomicInteger sequence = new AtomicInteger();
        return task -> new Thread(task, specification.name() + "-" + sequence.incrementAndGet());
    }

    @Override
    protected RejectedExecutionHandler rejectionPolicy() {
        return (task, executor) -> {
            if (executor.isShutdown()) {
                new ThreadPoolExecutor.AbortPolicy().rejectedExecution(task, executor);
            } else {
                task.run();
            }
        };
    }
}

package io.hyperraft.runtime.replica;

import io.hyperraft.tools.concurrent.BoundedExecutorFactory;
import io.hyperraft.tools.concurrent.ExecutorSpec;
import io.hyperraft.tools.concurrent.ManagedExecutor;
import io.hyperraft.tools.concurrent.ShutdownPolicy;

import java.util.concurrent.Executor;

/**
 * Routes node-wide WAL work without queuing another group behind an active force.
 *
 * <p>The dispatcher owns this lane. Its single managed worker starts lazily.
 * A competing group still has the original bounded executor. Neither path
 * executes writes on the dispatcher. The replica storage slot owns ordering,
 * failure handling and shutdown of the submitted command.
 */
final class PublicationLane implements AutoCloseable {
    @lombok.Getter(lombok.AccessLevel.PACKAGE)
    @lombok.experimental.Accessors(fluent = true)
    private final CompletionBatch completions = new CompletionBatch();

    private final ManagedExecutor writer = BoundedExecutorFactory.INSTANCE.create(
            new ExecutorSpec("hyperraft-publication", 1, 1, ShutdownPolicy.DRAIN));
    private final PublicationHandoff handoff = new PublicationHandoff();

    /**
     * A busy writer sends a competing operation to the bounded shared pool.
     * Both routes transfer ownership once. Rejections propagate to the caller.
     */
    void execute(StorageExecution command, Executor fallback) {
        if (!handoff.offer(command, writer.executor())) {
            fallback.execute(command);
        }
    }

    /**
     * Drains accepted writes. The server retains ownership of fallback work.
     */
    @Override
    public void close() {
        handoff.seal();
        writer.close();
    }
}

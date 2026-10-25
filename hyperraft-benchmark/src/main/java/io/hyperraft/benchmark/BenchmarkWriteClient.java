package io.hyperraft.benchmark;

import io.hyperraft.core.identity.GroupId;
import java.util.concurrent.CompletionStage;

/**
 * Bounded native write admission; success means committed and applied.
 *
 * <p>Adapters must not retry uncertain writes. Closing stops admission and
 * completes or explicitly rejects all accepted requests before returning.
 */
public interface BenchmarkWriteClient extends AutoCloseable {
    /**
     * Offers one write without automatic retry; rejection is an exceptional stage.
     */
    CompletionStage<Long> execute(GroupId group, BenchmarkCluster.IncrementCommand command);
    /**
     * Counts accepted requests whose client outcome is not yet completed.
     */
    int inflightCount();
    /**
     * Stops admission and explicitly resolves remaining client outcomes.
     */
    @Override
    void close();
}

package io.hyperraft.tools.concurrent.mailbox;

import java.util.function.Consumer;

/**
 * Provides bounded publication from multiple producers to one consuming owner.
 *
 * <p>The caller owns the consumer thread and must serialize drain calls. The
 * mailbox creates no workers and performs no business callbacks on producers.
 *
 * @param <T> the published work type
 */
public interface BatchMailbox<T> extends AutoCloseable {
    /**
     * Return the immutable ownership and capacity specification.
     * @return the specification used by the shared factory
     */
    MailboxSpec specification();

    /**
     * Returns reserved or published items as a point-in-time diagnostic value.
     *
     * <p>It may include a producer that has claimed capacity but has not yet
     * published. Admission must continue to use {@link #tryPublish(Object)}.
     */
    int pending();

    /**
     * Publish a non-null item without waiting for consumer capacity.
     * @param item the work to publish
     * @return {@code false} if full or closed; the caller still owns rejected work
     */
    boolean tryPublish(T item);

    /**
     * Consume at most the configured batch size in publication order.
     * <p>Each item is removed before its callback runs, permitting re-publication
     * from that callback. A throwing callback is not retried; later items remain
     * available for a subsequent drain, including a shutdown discard drain.
     * @param consumer the callback invoked by the caller's thread
     * @return the number of consumed items
     */
    int drain(Consumer<? super T> consumer);

    /**
     * Stop admission and wait for already admitted producers to finish publishing.
     * <p>No consumer callback is invoked. After this method returns, the single
     * consumer must drain accepted items to execution or explicit rejection.
     */
    @Override
    void close();
}

package io.hyperraft.observability.metric;

/**
 * Prebound, thread-safe counter recording contract.
 *
 * <p>Recording never registers a meter or performs I/O. A disabled handle
 * discards events without allocating or blocking.
 */
@FunctionalInterface
public interface CounterHandle {
    CounterHandle DISABLED = amount -> {};

    /**
     * Adds a nonnegative amount to the counter.
     *
     * @param amount count or bytes to add
     */
    void add(long amount);

    default void increment() {
        add(1);
    }
}

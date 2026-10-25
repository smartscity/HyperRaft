package io.hyperraft.benchmark;

/**
 * Shared Counter business state, mutated only by its replica's apply thread.
 *
 * <p>The volatile publication supports read-only verification after writes drain.
 */
public final class CounterValue {
    private volatile long value;

    /**
     * Applies one deterministic increment and returns the resulting value.
     */
    public long increment(long delta) {
        value = Math.addExact(value, delta);
        return value;
    }

    /**
     * Returns the most recently published application value.
     */
    public long value() {
        return value;
    }
}

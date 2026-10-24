package io.hyperraft.benchmark;

import io.hyperraft.core.command.Command;
import io.hyperraft.core.query.Query;
import io.hyperraft.core.state.StateMachine;

/**
 * Owns the identical deterministic business state for every benchmark topology.
 *
 * <p>Only the framework State stripe mutates a counter. Its volatile view is
 * read-only diagnostics; it does not constitute a linearizable business read.
 */
final class CounterWorkload implements StateMachine {
    private volatile long value;

    @Override
    @SuppressWarnings("unchecked")
    public <R> R apply(Command<R> command) {
        if (!(command instanceof Increment increment)) {
            throw new IllegalArgumentException("unsupported counter command");
        }
        value += increment.delta();
        return (R) Long.valueOf(value);
    }

    @Override
    public <R> R query(Query<R> query) {
        throw new UnsupportedOperationException("benchmark does not issue Queries");
    }

    long value() {
        return value;
    }

    /**
     * Carries a deterministic increment and pre-generated encoded padding.
     */
    record Increment(long delta, byte[] padding) implements Command<Long> {
    }
}

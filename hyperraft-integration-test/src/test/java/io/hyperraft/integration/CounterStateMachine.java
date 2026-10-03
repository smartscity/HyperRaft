package io.hyperraft.integration;

import io.hyperraft.core.command.Command;
import io.hyperraft.core.query.Query;
import io.hyperraft.core.state.StateMachine;
import java.util.ArrayList;
import java.util.List;

/** A deterministic business model; no Raft implementation type appears here. */
final class CounterStateMachine implements StateMachine {
    record Add(long amount) implements Command { }
    record Value() implements Query<Long> { }

    private long value;
    private final List<Long> appliedAmounts = new ArrayList<>();

    @Override
    public synchronized void apply(Command command) {
        if (!(command instanceof Add add)) {
            throw new IllegalArgumentException("unexpected Counter command: " + command);
        }
        value += add.amount();
        appliedAmounts.add(add.amount());
    }

    @Override
    @SuppressWarnings("unchecked")
    public synchronized <R> R query(Query<R> query) {
        if (!(query instanceof Value)) {
            throw new IllegalArgumentException("unexpected Counter query: " + query);
        }
        return (R) Long.valueOf(value);
    }

    synchronized long observedValue() {
        return value;
    }

    synchronized List<Long> appliedAmounts() {
        return List.copyOf(appliedAmounts);
    }
}

package io.hyperraft.server;

import io.hyperraft.core.log.LogEntry;
import io.hyperraft.observability.metric.StateObservation;
import io.hyperraft.runtime.state.CommittedEntryApplier;

import java.util.Objects;

/**
 * Decorates actual business apply completion without changing stripe order.
 */
final class ObservedCommittedEntryApplier implements CommittedEntryApplier {
    private final CommittedEntryApplier delegate;
    private final StateObservation observation;

    ObservedCommittedEntryApplier(CommittedEntryApplier delegate,
                                  StateObservation observation) {
        this.delegate = Objects.requireNonNull(delegate, "delegate");
        this.observation = Objects.requireNonNull(observation, "observation");
    }

    @Override
    public void apply(LogEntry entry) throws Exception {
        apply(entry, null);
    }

    @Override
    public void apply(LogEntry entry, io.hyperraft.runtime.state.WriteApplication waiting) throws Exception {
        long started = System.nanoTime();
        try {
            delegate.apply(entry, waiting);
        } catch (Exception | Error failure) {
            observation.failed(System.nanoTime() - started);
            throw failure;
        }
        observation.completed(System.nanoTime() - started);
    }
}

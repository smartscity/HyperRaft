package io.hyperraft.runtime.state;

import java.util.concurrent.Semaphore;
import io.hyperraft.observability.metric.StateObservation;

/**
 * Holds one bounded auxiliary queue reservation until the stripe consumes it.
 *
 * <p>The single consumer releases the reservation before executing or
 * discarding the delegate, including when that callback fails. Snapshot and
 * observation work therefore cannot borrow committed-apply or query capacity.
 */
record AuxiliaryStateWork(StateWork delegate, Semaphore credits,
                          StateObservation observation, long queuedAt) implements StateWork {
    @Override
    public void execute() {
        credits.release();
        observation.dequeued(queuedAt);
        delegate.execute();
    }

    @Override
    public void discard() {
        credits.release();
        delegate.discard();
    }
}

package io.hyperraft.runtime.state;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Refreshes an idle Group's observation on its existing State stripe.
 *
 * <p>At most one such command is outstanding per Group. Rejection or shutdown
 * releases only its sampling flag and never changes business apply state.
 */
final class ApplyProgressWork implements StateWork {
    private final ApplyGroup group;
    private final AtomicBoolean pending;

    ApplyProgressWork(ApplyGroup group, AtomicBoolean pending) {
        this.group = group;
        this.pending = pending;
    }

    @Override
    public void execute() {
        try {
            group.sampleProgress();
        } finally {
            pending.set(false);
        }
    }

    @Override
    public void discard() {
        pending.set(false);
    }
}

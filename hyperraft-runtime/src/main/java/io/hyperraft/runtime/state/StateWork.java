package io.hyperraft.runtime.state;

/**
 * A bounded unit of work executed or discarded by its owning State stripe.
 */
interface StateWork {
    void execute();

    void discard();
}

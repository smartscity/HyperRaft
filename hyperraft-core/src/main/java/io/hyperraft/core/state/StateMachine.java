package io.hyperraft.core.state;

import io.hyperraft.core.command.Command;

/**
 * Applies committed Commands in log order. Implementations must be deterministic,
 * must not perform network or blocking external I/O, use wall-clock time or
 * randomness, or start asynchronous state mutations.
 */
public interface StateMachine {
    void apply(Command command);
}

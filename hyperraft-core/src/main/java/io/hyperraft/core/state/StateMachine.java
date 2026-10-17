package io.hyperraft.core.state;

import io.hyperraft.core.command.Command;
import io.hyperraft.core.query.Query;

/**
 * Applies committed Commands in log order. Implementations must be deterministic,
 * must not perform network or blocking external I/O, use wall-clock time or
 * randomness, or start asynchronous state mutations.
 */
public interface StateMachine {
    /**
     * Applies one committed business command and synchronously returns its stable result.
     *
     * <p>Every replica and startup replay computes the result. A business rejection is a
     * normal return value. Returned state must be immutable or a detached snapshot; Runtime
     * may encode it only for an eligible local caller. Throwing fails the apply boundary.
     *
     * @param command the decoded committed command
     * @param <R> the command's business result type
     * @return the direct business result, without framework receipt metadata
     */
    <R> R apply(Command<R> command);

    /**
     * Read-only, side-effect-free business query. Runtime serializes this callback
     * with apply for the same Group. It must not mutate application state, access
     * an external database or service, perform network I/O, start asynchronous
     * mutations, retain Runtime buffers, or block a Raft or Aeron thread.
     */
    <R> R query(Query<R> query);
}

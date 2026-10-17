package io.hyperraft.core.command;

/**
 * Business write intent binding its direct result type. Raft stores only its encoded bytes.
 *
 * @param <R> the stable business value returned by StateMachine apply
 */
public interface Command<R> {
}

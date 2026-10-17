package io.hyperraft.runtime.state;

import io.hyperraft.core.command.Command;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.core.log.LogEntryKind;
import io.hyperraft.core.state.StateMachine;
import io.hyperraft.transport.codec.CommandCodec;
import java.util.Objects;

/**
 * Decodes only at the committed apply boundary.
 */
public final class TypedStateMachineApplier implements CommittedEntryApplier {
    private final StateMachine stateMachine;
    private final CommandCodec codec;

    public TypedStateMachineApplier(StateMachine stateMachine, CommandCodec codec) {
        this.stateMachine = Objects.requireNonNull(stateMachine, "stateMachine");
        this.codec = Objects.requireNonNull(codec, "codec");
    }

    @Override
    public void apply(LogEntry entry) {
        apply(entry, null);
    }

    @Override
    public void apply(LogEntry entry, WriteApplication waiting) {
        if (entry.kind() == LogEntryKind.NO_OP) return;
        Command<?> command;
        try {
            command = codec.decode(entry.payload());
        } catch (RuntimeException failure) {
            throw new CommandDecodeFailure(failure);
        }
        applyCommand(command, waiting);
    }

    private <R> void applyCommand(Command<R> command, WriteApplication waiting) {
        R result = stateMachine.apply(command);
        if (waiting != null) {
            waiting.applied(command, result, codec);
        }
    }
}

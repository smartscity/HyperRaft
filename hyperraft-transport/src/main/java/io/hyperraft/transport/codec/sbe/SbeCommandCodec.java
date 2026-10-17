package io.hyperraft.transport.codec.sbe;

import io.hyperraft.core.command.Command;
import io.hyperraft.transport.codec.CommandCodec;
import io.hyperraft.transport.rpc.WriteRpcCodec;
import lombok.RequiredArgsConstructor;

/**
 * Adapts immutable SBE bindings to commands and direct typed write results.
 */
@RequiredArgsConstructor
final class SbeCommandCodec implements CommandCodec {
    private final SbeBindings bindings;

    @Override
    public byte[] encode(Command<?> command) {
        return bindings.encodeRequest(command, Command.class, WriteRpcCodec.MAX_COMMAND_BYTES);
    }

    @Override
    public Command<?> decode(byte[] payload) {
        return (Command<?>) bindings.decodeRequest(payload, Command.class, WriteRpcCodec.MAX_COMMAND_BYTES);
    }

    @Override
    public <R> byte[] encodeResult(Command<R> command, R result) {
        return bindings.encodeResult(command, result, Command.class, WriteRpcCodec.MAX_RESULT_BYTES);
    }

    @Override
    @SuppressWarnings("unchecked")
    public <R> R decodeResult(Command<R> command, byte[] payload) {
        return (R) bindings.decodeResult(command, payload, Command.class, WriteRpcCodec.MAX_RESULT_BYTES);
    }
}

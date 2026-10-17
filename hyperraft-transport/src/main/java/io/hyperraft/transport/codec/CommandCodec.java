package io.hyperraft.transport.codec;

import io.hyperraft.core.command.Command;

/**
 * Shared command and typed result encoding. Implementations are thread-safe and bounded.
 */
public interface CommandCodec {
    byte[] encode(Command<?> command);
    Command<?> decode(byte[] payload);

    /**
     * Encodes only a valid waiting write's stable result, after normal business apply.
     */
    default <R> byte[] encodeResult(Command<R> command, R result) {
        return RecordResultCodec.COMMAND_RESULTS.encode(result);
    }

    /**
     * Decodes the direct business value; failure does not imply business rollback.
     */
    default <R> R decodeResult(Command<R> command, byte[] payload) {
        return RecordResultCodec.COMMAND_RESULTS.decode(command.getClass(), Command.class, payload);
    }
}

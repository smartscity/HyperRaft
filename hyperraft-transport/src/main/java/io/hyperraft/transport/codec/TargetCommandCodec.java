package io.hyperraft.transport.codec;

import io.hyperraft.core.command.Command;
import java.nio.ByteBuffer;

/**
 * Adds bounded caller-target encoding while preserving the byte-array codec API.
 *
 * <p>Implementations are thread-safe and retain no supplied buffer. Lengths describe
 * the exact same representation returned by the original encode methods. A target
 * must be writable with sufficient remaining bytes before mutation; successful
 * writes advance by the exact length and preserve order. Adapter failure may change
 * bytes but must not advance caller position or publish a successful result.
 */
public interface TargetCommandCodec extends CommandCodec {
    /**
     * Validates a command and returns its complete framed length.
     */
    int encodedLength(Command<?> command);

    /**
     * Encodes one validated command into caller-owned storage.
     */
    void encodeTo(Command<?> command, ByteBuffer destination);

    /**
     * Validates the request/result association and returns its complete framed length.
     */
    <R> int resultEncodedLength(Command<R> command, R result);

    /**
     * Encodes the request's direct business result without changing Apply semantics.
     */
    <R> void encodeResultTo(Command<R> command, R result, ByteBuffer destination);
}

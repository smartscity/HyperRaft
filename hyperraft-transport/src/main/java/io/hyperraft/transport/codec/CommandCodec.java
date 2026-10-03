package io.hyperraft.transport.codec;

import io.hyperraft.core.command.Command;

/**
 * One application codec shared by Client encode and Replica apply decode.
 */
public interface CommandCodec {
    byte[] encode(Command command);
    Command decode(byte[] payload);
}

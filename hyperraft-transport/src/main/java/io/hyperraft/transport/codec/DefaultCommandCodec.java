package io.hyperraft.transport.codec;

import io.hyperraft.core.command.Command;
import io.hyperraft.tools.binary.BinaryReader;
import io.hyperraft.tools.binary.BinaryWriter;
import io.hyperraft.transport.codec.record.RecordPayloadCodec;
import io.hyperraft.transport.rpc.WriteRpcCodec;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * Versioned Command envelope; reflection and field encodings belong to its
 * record codec.
 */
public final class DefaultCommandCodec implements CommandCodec {
    private static final int VERSION = 1;
    private static final int MAX_TYPE_BYTES = 1024;
    private final RecordPayloadCodec records = RecordPayloadCodec.command();

    @Override
    public byte[] encode(Command<?> command) {
        if (command == null || !command.getClass().isRecord()) {
            throw new IllegalArgumentException("Default codec supports record Commands only");
        }
        try {
            ByteArrayOutputStream buffer = new BoundedPayloadOutput(WriteRpcCodec.MAX_COMMAND_BYTES);
            DataOutputStream output = new DataOutputStream(buffer);
            output.writeByte(VERSION);
            BinaryWriter.putBytes(
                    output,
                    command.getClass().getName().getBytes(StandardCharsets.UTF_8),
                    MAX_TYPE_BYTES);
            records.writeRecord(output, command, 0);
            byte[] encoded = buffer.toByteArray();
            if (encoded.length > WriteRpcCodec.MAX_COMMAND_BYTES) {
                throw new IllegalArgumentException("encoded Command exceeds 32 KiB");
            }
            return encoded;
        } catch (IOException | ReflectiveOperationException failure) {
            throw new IllegalArgumentException("Command encode failed", failure);
        }
    }

    @Override
    public Command<?> decode(byte[] payload) {
        if (payload == null || payload.length > WriteRpcCodec.MAX_COMMAND_BYTES) {
            throw new IllegalArgumentException("Command payload size");
        }
        try {
            DataInputStream input = new DataInputStream(new ByteArrayInputStream(payload));
            if (input.readUnsignedByte() != VERSION) {
                throw new IllegalArgumentException("Command codec version");
            }
            String name =
                    new String(
                            BinaryReader.readBytes(input, MAX_TYPE_BYTES, false),
                            StandardCharsets.UTF_8);
            ClassLoader loader = Thread.currentThread().getContextClassLoader();
            Class<?> type =
                    Class.forName(
                            name,
                            false,
                            loader == null ? DefaultCommandCodec.class.getClassLoader() : loader);
            if (!Command.class.isAssignableFrom(type)) {
                throw new IllegalArgumentException("encoded type is not a Command");
            }
            Command<?> command = (Command<?>) records.readRecord(input, type, 0);
            if (input.available() != 0) {
                throw new IllegalArgumentException("trailing Command bytes");
            }
            return command;
        } catch (IOException | ReflectiveOperationException failure) {
            throw new IllegalArgumentException("Command decode failed", failure);
        }
    }
}

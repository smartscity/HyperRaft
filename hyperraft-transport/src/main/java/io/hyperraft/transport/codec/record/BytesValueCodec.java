package io.hyperraft.transport.codec.record;

import io.hyperraft.tools.binary.BinaryReader;
import io.hyperraft.tools.binary.BinaryWriter;

import lombok.RequiredArgsConstructor;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.function.Function;

/**
 * String, byte array, or enum representation, with the legacy Command null
 * marker when needed.
 */
@RequiredArgsConstructor
final class BytesValueCodec implements ValueCodec {
    private final Function<Object, byte[]> encode;
    private final Function<byte[], Object> decode;
    private final int limit;
    private final boolean nullable;

    @Override
    public void write(DataOutputStream output, Object value, int depth) throws IOException {
        if (nullable && value == null) {
            output.writeInt(-1);
        } else {
            BinaryWriter.putBytes(output, encode.apply(value), limit);
        }
    }

    @Override
    public Object read(DataInputStream input, int depth) throws IOException {
        byte[] bytes = BinaryReader.readBytes(input, limit, nullable);
        return bytes == null ? null : decode.apply(bytes);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    static ValueCodec forType(Class<?> type, int limit, boolean nullable) {
        if (type == byte[].class) {
            return new BytesValueCodec(value -> (byte[]) value, value -> value, limit, nullable);
        }
        if (type == String.class) {
            return new BytesValueCodec(
                    value -> ((String) value).getBytes(StandardCharsets.UTF_8),
                    value -> new String(value, StandardCharsets.UTF_8),
                    limit,
                    nullable);
        }
        return new BytesValueCodec(
                value -> ((Enum<?>) value).name().getBytes(StandardCharsets.UTF_8),
                value ->
                        Enum.valueOf(
                                (Class<? extends Enum>) type,
                                new String(value, StandardCharsets.UTF_8)),
                limit,
                nullable);
    }
}

package io.hyperraft.tools.binary;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;

import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

/**
 * Stateless binary framing, with explicit allocation and field-size limits.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class BinaryWriter {
    public static ByteBuffer allocate(int size) {
        return ByteBuffer.allocate(size).order(ByteOrder.BIG_ENDIAN);
    }

    public static void putBytes(ByteBuffer target, byte[] value) {
        target.putInt(value.length).put(value);
    }

    public static void putBytes(DataOutputStream target, byte[] bytes, int maximum)
            throws IOException {
        if (bytes.length > maximum) {
            throw new IllegalArgumentException("binary field size");
        }
        target.writeInt(bytes.length);
        target.write(bytes);
    }

    public static byte[] utf8(String value, int minimum, int maximum) {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        if (bytes.length < minimum || bytes.length > maximum) {
            throw new IllegalArgumentException("UTF-8 field size");
        }
        return bytes;
    }
}

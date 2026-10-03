package io.hyperraft.tools.binary;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;

import java.io.DataInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

/**
 * Stateless big-endian framing operations; callers own schemas and field
 * limits.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class BinaryReader {
    public static ByteBuffer wrap(byte[] bytes, int maximum) {
        if (bytes == null || bytes.length > maximum) {
            throw new IllegalArgumentException("binary frame size");
        }
        return ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN);
    }

    public static byte[] readBytes(ByteBuffer source, int maximum) {
        int length = source.getInt();
        if (length < 0 || length > maximum || length > source.remaining()) {
            throw new IllegalArgumentException("binary field length");
        }
        byte[] value = new byte[length];
        source.get(value);
        return value;
    }

    public static byte[] readBytes(DataInputStream source, int maximum, boolean nullable)
            throws IOException {
        int length = source.readInt();
        if (nullable && length == -1) {
            return null;
        }
        if (length < 0 || length > maximum || length > source.available()) {
            throw new IllegalArgumentException("binary field length");
        }
        byte[] value = new byte[length];
        source.readFully(value);
        return value;
    }

    public static String readString(ByteBuffer source, int maximum) {
        return new String(readBytes(source, maximum), StandardCharsets.UTF_8);
    }

    public static boolean readBoolean(ByteBuffer source) {
        byte value = source.get();
        if (value != 0 && value != 1) {
            throw new IllegalArgumentException("binary boolean");
        }
        return value == 1;
    }

    public static void requireEnd(ByteBuffer source) {
        if (source.hasRemaining()) {
            throw new IllegalArgumentException("trailing binary bytes");
        }
    }
}

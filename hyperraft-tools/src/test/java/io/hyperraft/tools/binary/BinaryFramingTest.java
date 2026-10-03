package io.hyperraft.tools.binary;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.util.HexFormat;

class BinaryFramingTest {
    @Test
    void lengthPrefixAndByteOrderHaveStableBytes() {
        ByteBuffer buffer = BinaryWriter.allocate(7);
        BinaryWriter.putBytes(buffer, new byte[] {1, 2, 3});
        assertEquals("00000003010203", HexFormat.of().formatHex(buffer.array()));
        buffer.flip();
        assertArrayEquals(new byte[] {1, 2, 3}, BinaryReader.readBytes(buffer, 3));
        BinaryReader.requireEnd(buffer);
    }

    @Test
    void malformedLengthsAndNonCanonicalBooleansAreRejected() {
        assertThrows(
                IllegalArgumentException.class,
                () -> BinaryReader.readBytes(ByteBuffer.wrap(new byte[] {-1, -1, -1, -1}), 100));
        assertThrows(
                IllegalArgumentException.class,
                () -> BinaryReader.readBytes(ByteBuffer.wrap(new byte[] {0, 0, 0, 2, 1}), 100));
        assertThrows(
                IllegalArgumentException.class,
                () -> BinaryReader.readBoolean(ByteBuffer.wrap(new byte[] {2})));
        assertThrows(
                IllegalArgumentException.class,
                () -> BinaryReader.requireEnd(ByteBuffer.wrap(new byte[] {1})));
    }
}

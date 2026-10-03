package io.hyperraft.transport.codec;

import io.hyperraft.tools.binary.BinaryReader;
import io.hyperraft.tools.binary.BinaryWriter;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;

import java.nio.ByteBuffer;

/**
 * Shared UTF-8 field encoding for wire identities and reply hosts.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class ProtocolText {
    public static final int MAX_BYTES = 1024;

    /**
     * Required outbound fields are nonempty and bounded by encoded bytes.
     */
    public static byte[] encode(String value) {
        return BinaryWriter.utf8(value, 1, MAX_BYTES);
    }

    /**
     * Empty text is retained for optional leader hints; callers validate
     * required identities.
     */
    public static String read(ByteBuffer source) {
        return BinaryReader.readString(source, MAX_BYTES);
    }
}

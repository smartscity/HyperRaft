package io.hyperraft.core.governance;

import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

/**
 * Encodes the bounded canonical value grammar shared by plans and governed steps.
 *
 * <p>Objects are sorted by unsigned UTF-8 bytes; arrays retain their declared
 * order. Numbers must already have been normalized into schema-checked decimal
 * strings. This encoder neither normalizes identities nor signs or authorizes
 * the supplied content. It uses only JDK types and retains no mutable state.
 */
public final class CanonicalGovernanceEncoding {
    public static final int MAX_BYTES = 1024 * 1024;
    public static final int MAX_TEXT_BYTES = 1024;
    private static final int MAX_DEPTH = 16;

    private CanonicalGovernanceEncoding() {}

    /**
     * Returns a fresh canonical image, rejecting excessive depth or size before writing.
     */
    public static byte[] encode(Object value) {
        ByteBuffer output = ByteBuffer.allocate(MAX_BYTES);
        write(output, value, 0);
        return Arrays.copyOf(output.array(), output.position());
    }

    /**
     * Computes a domain-separated SHA-256 digest over the canonical image.
     */
    public static String digest(String domain, Object value) {
        byte[] prefix = text(domain);
        if (!domain.matches("hyperraft-[a-z0-9-]+-v[1-9][0-9]*")) {
            throw new IllegalArgumentException("invalid governance digest domain");
        }
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            digest.update(prefix);
            digest.update((byte) 0);
            return HexFormat.of().formatHex(digest.digest(encode(value)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError("SHA-256 unavailable", impossible);
        }
    }

    /**
     * Validates an identity without accepting control characters or malformed UTF-16.
     */
    public static String identity(String value) {
        if (value == null || value.isBlank() || value.codePoints().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("invalid governance identity");
        }
        text(value);
        return value;
    }

    /**
     * Validates the canonical representation of a SHA-256 digest.
     */
    public static String requireDigest(String value) {
        if (value == null || !value.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException("invalid governance digest");
        }
        return value;
    }

    private static void write(ByteBuffer output, Object value, int depth) {
        if (depth > MAX_DEPTH) {
            throw new IllegalArgumentException("governance value depth exceeded");
        }
        if (value == null) {
            room(output, 1);
            output.put((byte) 0);
        } else if (value instanceof Boolean flag) {
            room(output, 1);
            output.put(flag ? (byte) 2 : (byte) 1);
        } else if (value instanceof String string) {
            byte[] bytes = text(string);
            room(output, 5 + bytes.length);
            output.put((byte) 3).putInt(bytes.length).put(bytes);
        } else if (value instanceof List<?> list) {
            room(output, 5);
            if (list.size() > MAX_BYTES) {
                throw new IllegalArgumentException("governance array bound exceeded");
            }
            output.put((byte) 4).putInt(list.size());
            for (Object item : list) {
                write(output, item, depth + 1);
            }
        } else if (value instanceof Map<?, ?> map) {
            room(output, 5);
            if (map.size() > MAX_BYTES / 6) {
                throw new IllegalArgumentException("governance object bound exceeded");
            }
            List<Key> keys = new ArrayList<>(map.size());
            for (Object key : map.keySet()) {
                if (!(key instanceof String name)) {
                    throw new IllegalArgumentException("governance keys must be strings");
                }
                keys.add(new Key(name, text(name)));
            }
            keys.sort((left, right) -> Arrays.compareUnsigned(left.bytes(), right.bytes()));
            output.put((byte) 5).putInt(keys.size());
            for (Key key : keys) {
                write(output, key.name(), depth + 1);
                write(output, map.get(key.name()), depth + 1);
            }
        } else {
            throw new IllegalArgumentException("unsupported governance value type");
        }
    }

    private static byte[] text(String value) {
        if (value == null || value.length() > MAX_TEXT_BYTES) {
            throw new IllegalArgumentException("governance text bound exceeded");
        }
        try {
            ByteBuffer encoded = StandardCharsets.UTF_8.newEncoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).encode(CharBuffer.wrap(value));
            if (encoded.remaining() > MAX_TEXT_BYTES) {
                throw new IllegalArgumentException("governance UTF-8 bound exceeded");
            }
            byte[] bytes = new byte[encoded.remaining()];
            encoded.get(bytes);
            return bytes;
        } catch (CharacterCodingException malformed) {
            throw new IllegalArgumentException("malformed governance text", malformed);
        }
    }

    private static void room(ByteBuffer output, int bytes) {
        if (bytes > output.remaining()) {
            throw new IllegalArgumentException("governance canonical image bound exceeded");
        }
    }

    private record Key(String name, byte[] bytes) {}
}

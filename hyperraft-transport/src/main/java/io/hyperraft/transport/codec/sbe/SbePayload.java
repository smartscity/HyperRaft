package io.hyperraft.transport.codec.sbe;

import static io.hyperraft.transport.codec.sbe.SbeCodecException.Reason.*;

import java.nio.ByteOrder;
import java.nio.ByteBuffer;
import java.util.Objects;
import org.agrona.DirectBuffer;
import org.agrona.MutableDirectBuffer;
import org.agrona.concurrent.UnsafeBuffer;

/**
 * Owns one immutable message binding and bounded, invocation-local SBE framing.
 */
final class SbePayload<T> {
    private static final int HEADER_BYTES = 8;
    private static final ByteOrder ORDER = ByteOrder.LITTLE_ENDIAN;

    private final SbeMessageCodec<T> adapter;
    private final Class<T> javaType;
    private final SbeMessageType type;

    SbePayload(SbeMessageCodec<T> adapter) {
        this.adapter = Objects.requireNonNull(adapter, "adapter");
        this.javaType = Objects.requireNonNull(adapter.javaType(), "javaType");
        this.type = Objects.requireNonNull(adapter.messageType(), "messageType");
        if (javaType.isPrimitive()) {
            throw new IllegalArgumentException("SBE mappings require boxed Java types");
        }
    }

    Class<T> javaType() {
        return javaType;
    }

    int identity() {
        return type.identity();
    }

    byte[] encode(Object value, int maxBytes) {
        byte[] bytes = new byte[encodedLength(value, maxBytes)];
        encodeSized(cast(value), ByteBuffer.wrap(bytes), bytes.length);
        return bytes;
    }

    int encodedLength(Object value, int maxBytes) {
        T typed = cast(value);
        try {
            int length = adapter.encodedLength(typed);
            if (length < type.blockLength() || length > maxBytes - HEADER_BYTES) {
                throw new SbeCodecException(SIZE_LIMIT, "SBE body exceeds its encoding bounds");
            }
            return HEADER_BYTES + length;
        } catch (SbeCodecException failure) {
            throw failure;
        } catch (RuntimeException failure) {
            throw new SbeCodecException(ADAPTER_FAILURE, "SBE adapter could not size", failure);
        }
    }

    void encodeTo(Object value, int maxBytes, ByteBuffer destination) {
        int total = encodedLength(value, maxBytes);
        encodeSized(cast(value), destination, total);
    }

    private void encodeSized(T typed, ByteBuffer destination, int total) {
        Objects.requireNonNull(destination, "destination");
        if (destination.isReadOnly() || destination.remaining() < total) {
            throw new IllegalArgumentException("SBE destination is read-only or too small");
        }
        try {
            int position = destination.position();
            adapter.encode(typed, new UnsafeBuffer(destination, position + HEADER_BYTES,
                    total - HEADER_BYTES));
            MutableDirectBuffer header = new UnsafeBuffer(destination, position, HEADER_BYTES);
            header.putShort(0, (short) type.blockLength(), ORDER);
            header.putShort(2, (short) type.templateId(), ORDER);
            header.putShort(4, (short) type.schemaId(), ORDER);
            header.putShort(6, (short) type.version(), ORDER);
            destination.position(position + total);
        } catch (SbeCodecException failure) {
            throw failure;
        } catch (RuntimeException failure) {
            throw new SbeCodecException(ADAPTER_FAILURE, "SBE adapter could not encode", failure);
        }
    }

    T decode(byte[] bytes, int maxBytes) {
        DirectBuffer header = header(bytes, maxBytes);
        if (identity(header) != type.identity()
                || unsigned(header, 0) != type.blockLength()
                || unsigned(header, 6) != type.version()) {
            throw new SbeCodecException(SCHEMA_MISMATCH, "unexpected SBE message layout");
        }
        int length = bytes.length - HEADER_BYTES;
        if (length < type.blockLength()) {
            throw new SbeCodecException(MALFORMED_PAYLOAD, "truncated SBE fixed block");
        }
        try {
            SbeDecoded<T> decoded = Objects.requireNonNull(
                    adapter.decode(new UnsafeBuffer(bytes, HEADER_BYTES, length)), "decoded");
            if (decoded.consumedBytes() != length) {
                throw new SbeCodecException(MALFORMED_PAYLOAD, "unconsumed SBE body bytes");
            }
            return cast(decoded.value());
        } catch (SbeCodecException failure) {
            throw failure;
        } catch (IllegalArgumentException | IndexOutOfBoundsException failure) {
            throw new SbeCodecException(MALFORMED_PAYLOAD, "invalid SBE body", failure);
        } catch (RuntimeException failure) {
            throw new SbeCodecException(ADAPTER_FAILURE, "SBE adapter could not decode", failure);
        }
    }

    static int identity(byte[] bytes, int maxBytes) {
        return identity(header(bytes, maxBytes));
    }

    private static DirectBuffer header(byte[] bytes, int maxBytes) {
        if (bytes == null || bytes.length < HEADER_BYTES) {
            throw new SbeCodecException(MALFORMED_PAYLOAD, "missing SBE header");
        }
        if (bytes.length > maxBytes) {
            throw new SbeCodecException(SIZE_LIMIT, "SBE payload exceeds RPC limit");
        }
        return new UnsafeBuffer(bytes);
    }

    private static int identity(DirectBuffer header) {
        return (unsigned(header, 4) << 16) | unsigned(header, 2);
    }

    private static int unsigned(DirectBuffer buffer, int offset) {
        return Short.toUnsignedInt(buffer.getShort(offset, ORDER));
    }

    private T cast(Object value) {
        if (value != null && !javaType.isInstance(value)) {
            throw new SbeCodecException(VALUE_TYPE, "unexpected SBE business value type");
        }
        return javaType.cast(value);
    }
}

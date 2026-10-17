package io.hyperraft.transport.codec;

import java.io.ByteArrayOutputStream;

/**
 * Caps cumulative temporary result bytes before buffer growth.
 */
final class BoundedPayloadOutput extends ByteArrayOutputStream {
    private final int limit;

    BoundedPayloadOutput(int limit) {
        this.limit = limit;
    }

    @Override
    public synchronized void write(int value) {
        requireSpace(1);
        super.write(value);
    }

    @Override
    public synchronized void write(byte[] value, int offset, int length) {
        requireSpace(length);
        super.write(value, offset, length);
    }

    private void requireSpace(int length) {
        if (length < 0 || length > limit - count) {
            throw new IllegalArgumentException("encoded payload exceeds bound");
        }
    }
}

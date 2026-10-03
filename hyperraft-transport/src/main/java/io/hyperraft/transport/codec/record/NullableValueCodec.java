package io.hyperraft.transport.codec.record;

import lombok.RequiredArgsConstructor;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;

/**
 * Query format's presence marker, independent of the underlying value strategy.
 */
@RequiredArgsConstructor
final class NullableValueCodec implements ValueCodec {
    private final ValueCodec delegate;

    @Override
    public void write(DataOutputStream output, Object value, int depth)
            throws IOException, ReflectiveOperationException {
        output.writeBoolean(value != null);
        if (value != null) {
            delegate.write(output, value, depth);
        }
    }

    @Override
    public Object read(DataInputStream input, int depth)
            throws IOException, ReflectiveOperationException {
        return input.readBoolean() ? delegate.read(input, depth) : null;
    }
}

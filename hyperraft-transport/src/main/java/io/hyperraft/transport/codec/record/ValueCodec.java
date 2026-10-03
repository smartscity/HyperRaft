package io.hyperraft.transport.codec.record;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;

/**
 * One record field's encoding strategy, including its null representation.
 */
interface ValueCodec {
    void write(DataOutputStream output, Object value, int depth)
            throws IOException, ReflectiveOperationException;

    Object read(DataInputStream input, int depth) throws IOException, ReflectiveOperationException;
}

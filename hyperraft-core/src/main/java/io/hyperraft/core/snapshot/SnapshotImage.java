package io.hyperraft.core.snapshot;

import java.io.IOException;
import java.io.OutputStream;

/**
 * Stable application-owned image captured at one State stripe apply position.
 *
 * <p>The image is immutable until closed. Its bytes are streamed on a shared
 * storage worker; HyperRaft never holds the complete payload in one byte array.
 */
public interface SnapshotImage extends AutoCloseable {
    void writeTo(OutputStream destination) throws IOException;

    @Override
    default void close() throws IOException {}
}

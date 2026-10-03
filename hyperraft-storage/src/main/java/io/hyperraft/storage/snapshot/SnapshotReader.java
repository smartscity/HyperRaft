package io.hyperraft.storage.snapshot;

import java.io.IOException;
import java.io.InputStream;

/**
 * Pinned sequential reader; the caller closes it after recovery or transfer.
 */
public interface SnapshotReader extends AutoCloseable {
    SnapshotDescriptor descriptor();

    InputStream stream() throws IOException;

    byte[] readChunk(long offset, int maximum) throws IOException;

    @Override
    void close() throws IOException;
}

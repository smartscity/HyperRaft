package io.hyperraft.storage.snapshot;

/**
 * One temporary Group-local install stream; incomplete data has no authority.
 */
public interface IncomingSnapshot extends AutoCloseable {
    SnapshotDescriptor descriptor();

    long expectedOffset();

    long append(long offset, byte[] bytes);

    SnapshotDescriptor finish();

    @Override
    void close();
}

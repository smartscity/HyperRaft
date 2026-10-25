package io.hyperraft.storage.file;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;

/**
 * Internal channel-operation adapter for durable file writes and force failures.
 *
 * <p>Production always uses SYSTEM. The explicit adapter lets storage tests fail
 * a real partial write or force without abusing non-authoritative observers.
 * It is not a durability configuration and supplies no asynchronous/no-sync mode.
 */
public interface DurableFileIo {
    DurableFileIo SYSTEM = new DurableFileIo() {
        @Override
        public void write(FileChannel channel, ByteBuffer bytes) throws IOException {
            while (bytes.hasRemaining()) {
                channel.write(bytes);
            }
        }

        @Override
        public void force(FileChannel channel, boolean metadata) throws IOException {
            channel.force(metadata);
        }
    };

    void write(FileChannel channel, ByteBuffer bytes) throws IOException;

    void force(FileChannel channel, boolean metadata) throws IOException;
}

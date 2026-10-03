package io.hyperraft.storage.snapshot;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;

/**
 * Pinned file channel for one validated generation, with bounded chunk reads.
 */
final class FileSnapshotReader implements SnapshotReader {
    private final SnapshotDescriptor descriptor;
    private final FileChannel channel;

    FileSnapshotReader(SnapshotDescriptor descriptor, FileChannel channel) {
        this.descriptor = descriptor;
        this.channel = channel;
    }

    @Override
    public SnapshotDescriptor descriptor() {
        return descriptor;
    }

    @Override
    public InputStream stream() throws IOException {
        channel.position(0);
        return Channels.newInputStream(channel);
    }

    @Override
    public byte[] readChunk(long offset, int maximum) throws IOException {
        if (offset < 0 || offset > descriptor.payloadLength() || maximum < 1 || maximum > 32 * 1024) {
            throw new IllegalArgumentException("invalid snapshot chunk range");
        }
        int length = (int) Math.min(maximum, descriptor.payloadLength() - offset);
        ByteBuffer buffer = ByteBuffer.allocate(length);
        while (buffer.hasRemaining()) {
            if (channel.read(buffer, offset + buffer.position()) < 0) {
                throw new IOException("truncated Snapshot payload");
            }
        }
        return buffer.array();
    }

    @Override
    public void close() throws IOException {
        channel.close();
    }
}

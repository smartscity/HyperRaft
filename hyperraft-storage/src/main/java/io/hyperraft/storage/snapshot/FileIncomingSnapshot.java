package io.hyperraft.storage.snapshot;

import io.hyperraft.storage.snapshot.SnapshotFailure.Reason;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HexFormat;

/**
 * One bounded ordered install stream, idempotent for duplicate verified chunks.
 */
final class FileIncomingSnapshot implements IncomingSnapshot {
    private final FileSnapshotStorage store;
    private final SnapshotDescriptor descriptor;
    private final Path staging;
    private final FileChannel payload;
    private final MessageDigest digest = FileSnapshotStorage.digest();
    private long expectedOffset;
    private boolean closed;

    FileIncomingSnapshot(FileSnapshotStorage store, SnapshotDescriptor descriptor, Path staging) {
        this.store = store;
        this.descriptor = descriptor;
        this.staging = staging;
        try {
            payload = FileChannel.open(staging.resolve("payload.bin"),
                    StandardOpenOption.CREATE_NEW, StandardOpenOption.READ, StandardOpenOption.WRITE);
        } catch (IOException failure) {
            FileSnapshotStorage.removeStaging(staging);
            throw new SnapshotFailure(Reason.IO_FAILURE, "unable to create install payload", failure);
        }
    }

    @Override
    public SnapshotDescriptor descriptor() {
        return descriptor;
    }

    @Override
    public long expectedOffset() {
        return expectedOffset;
    }

    @Override
    public long append(long offset, byte[] bytes) {
        if (closed || bytes == null || bytes.length > FileSnapshotStorage.MAX_CHUNK_BYTES
                || offset < 0 || offset > descriptor.payloadLength()
                || bytes.length > descriptor.payloadLength() - offset) {
            throw new SnapshotFailure(Reason.INVALID_CHUNK, "invalid Snapshot chunk");
        }
        if (offset > expectedOffset) {
            throw new SnapshotFailure(Reason.INVALID_CHUNK, "Snapshot chunk ahead of expected offset");
        }
        try {
            if (offset < expectedOffset) {
                if (offset + bytes.length > expectedOffset || !matches(offset, bytes)) {
                    throw new SnapshotFailure(Reason.INVALID_CHUNK, "conflicting duplicate Snapshot chunk");
                }
                return expectedOffset;
            }
            ByteBuffer source = ByteBuffer.wrap(bytes);
            while (source.hasRemaining()) {
                payload.write(source, expectedOffset + source.position());
            }
            digest.update(bytes);
            expectedOffset += bytes.length;
            return expectedOffset;
        } catch (IOException failure) {
            throw new SnapshotFailure(Reason.IO_FAILURE, "unable to append Snapshot chunk", failure);
        }
    }

    private boolean matches(long offset, byte[] expected) throws IOException {
        ByteBuffer read = ByteBuffer.allocate(expected.length);
        while (read.hasRemaining()) {
            if (payload.read(read, offset + read.position()) < 0) {
                return false;
            }
        }
        return Arrays.equals(read.array(), expected);
    }

    @Override
    public SnapshotDescriptor finish() {
        if (closed || expectedOffset != descriptor.payloadLength()) {
            throw new SnapshotFailure(Reason.INVALID_CHUNK, "incomplete Snapshot transfer");
        }
        try {
            payload.force(true);
            payload.close();
            closed = true;
            String actual = HexFormat.of().formatHex(digest.digest());
            if (!actual.equals(descriptor.snapshot().snapshotId().value())) {
                throw new SnapshotFailure(Reason.CORRUPT_SNAPSHOT, "incoming Snapshot checksum mismatch");
            }
            return store.completeInstall(staging, descriptor);
        } catch (IOException failure) {
            throw new SnapshotFailure(Reason.IO_FAILURE, "unable to force incoming Snapshot", failure);
        } finally {
            FileSnapshotStorage.removeStaging(staging);
        }
    }

    @Override
    public void close() {
        if (!closed) {
            closed = true;
            try {
                payload.close();
            } catch (IOException ignored) {
                // Temporary install data has no authority.
            }
            FileSnapshotStorage.removeStaging(staging);
        }
    }
}

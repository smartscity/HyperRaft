package io.hyperraft.storage.log;

import io.hyperraft.core.log.LogEntry;
import io.hyperraft.storage.file.DurableFileIo;
import io.hyperraft.storage.file.StorageIoFailure;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import lombok.RequiredArgsConstructor;

/**
 * Owns one reusable active segment descriptor for a serialized storage owner.
 *
 * <p>Binding another segment releases the previous descriptor. Index mutation
 * remains in LogSegment and occurs only after this writer's data force succeeds.
 */
@RequiredArgsConstructor
final class ActiveSegmentWriter implements AutoCloseable {
    private final DurableFileIo io;
    private final LogIoObserver observer;
    private final LogWriteBuffers writeBuffers;
    private Path path;
    private FileChannel channel;

    /**
     * Writes prevalidated records in bounded chunks and retains the original data force.
     *
     * <p>The lease returns after synchronous writes consume its bytes, before force.
     * A partial or failed write cannot publish segment indexes; the enclosing log
     * owner poisons failed mutations and recovers against authoritative metadata.
     */
    void append(Path target, long position, List<LogEntry> entries,
                LogRecordCodec codec, int writtenBytes) {
        try {
            try (var lease = writeBuffers.acquire()) {
                bind(target);
                channel.position(position);
                ByteBuffer bytes = lease.buffer();
                for (LogEntry entry : entries) {
                    if (bytes.remaining() < codec.encodedLength(entry)) {
                        writeChunk(bytes);
                    }
                    codec.encodeInto(entry, bytes);
                }
                writeChunk(bytes);
            }
            observer.wrote(writtenBytes);
            LogSegment.force(channel, false, observer, io);
        } catch (IOException failure) {
            throw new StorageIoFailure("unable to append log segment " + target, failure);
        }
    }

    private void writeChunk(ByteBuffer bytes) throws IOException {
        bytes.flip();
        while (bytes.hasRemaining()) {
            int before = bytes.position();
            int limit = bytes.limit();
            io.write(channel, bytes);
            if (bytes.position() <= before || bytes.limit() != limit) {
                throw new IOException("log write made no progress or changed bounds");
            }
        }
        bytes.clear();
    }

    private void bind(Path target) throws IOException {
        if (target.equals(path)) {
            return;
        }
        close();
        channel = FileChannel.open(target, StandardOpenOption.WRITE);
        path = target;
    }

    /**
     * Releases the active descriptor before rotation, deletion or owner shutdown.
     */
    @Override
    public void close() {
        FileChannel previous = channel;
        channel = null;
        path = null;
        if (previous != null) {
            try {
                previous.close();
            } catch (IOException failure) {
                throw new StorageIoFailure("unable to close active log segment", failure);
            }
        }
    }
}

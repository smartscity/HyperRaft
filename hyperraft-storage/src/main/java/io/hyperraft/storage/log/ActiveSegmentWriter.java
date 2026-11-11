package io.hyperraft.storage.log;

import io.hyperraft.storage.file.DurableFileIo;
import io.hyperraft.storage.file.StorageIoFailure;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;

/**
 * Owns one reusable active segment descriptor for a serialized storage owner.
 *
 * <p>Binding another segment releases the previous descriptor. Index mutation
 * remains in LogSegment and occurs only after this writer's data force succeeds.
 */
final class ActiveSegmentWriter implements AutoCloseable {
    private final DurableFileIo io;
    private final LogIoObserver observer;
    private Path path;
    private FileChannel channel;

    ActiveSegmentWriter(DurableFileIo io, LogIoObserver observer) {
        this.io = io;
        this.observer = observer;
    }

    void append(Path target, long position, List<ByteBuffer> records, int writtenBytes) {
        try {
            bind(target);
            channel.position(position);
            for (ByteBuffer record : records) {
                io.write(channel, record);
            }
            observer.wrote(writtenBytes);
            LogSegment.force(channel, false, observer, io);
        } catch (IOException failure) {
            throw new StorageIoFailure("unable to append log segment " + target, failure);
        }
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

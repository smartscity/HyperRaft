package io.hyperraft.storage.log;

import io.hyperraft.storage.file.AtomicStorageFile;
import io.hyperraft.storage.file.DurableFileIo;
import io.hyperraft.storage.file.StorageIoFailure;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.UUID;

/**
 * Owns bounded sequential durable publication of one replica's metadata.
 *
 * <p>The FileLogStorage mutation owner serializes every operation. Ordinary
 * updates force this existing file; checkpoint replacement is bounded to one per
 * 4096 updates. No update is published in memory before its force succeeds.
 */
final class LogMetadataJournal implements AutoCloseable {
    static final int MAX_RECORDS = 4096;
    static final int MAX_BYTES = LogMetadataJournalCodec.HEADER_BYTES
            + MAX_RECORDS * LogMetadataJournalCodec.RECORD_BYTES;
    static final String FILE_NAME = "log.meta.journal";
    private final Path path;
    private final UUID identity;
    private final LogIoObserver observer;
    private final DurableFileIo io;
    private final LogMetadataJournalCodec codec = new LogMetadataJournalCodec();
    private final ByteBuffer updateScratch = ByteBuffer.allocate(LogMetadataJournalCodec.RECORD_BYTES);
    private Cursor cursor;
    private FileChannel channel;

    private record Cursor(long sequence, DurableLogMetadata metadata, int records) {}

    private LogMetadataJournal(Path path, UUID identity, LogIoObserver observer, DurableFileIo io) {
        this.path = path;
        this.identity = identity;
        this.observer = observer;
        this.io = io;
    }

    /**
     * Upgrades an already recovered legacy boundary, publishing the guard last.
     */
    static LogMetadataJournal migrate(Path directory, AtomicStorageFile guard,
                                      DurableLogMetadata baseline, LogIoObserver observer,
                                      DurableFileIo io) {
        var journal = new LogMetadataJournal(directory.resolve(FILE_NAME), UUID.randomUUID(), observer, io);
        journal.cursor = new Cursor(0, baseline, 0);
        journal.checkpointFile().replace(journal.codec.encodeCheckpoint(journal.identity, 0, baseline));
        guard.replace(journal.codec.encodeGuard(journal.identity, baseline));
        journal.openChannel();
        return journal;
    }

    /**
     * Recovers only the journal named by the immutable guard identity.
     */
    static LogMetadataJournal recover(Path directory, byte[] guardBytes,
                                      LogIoObserver observer, DurableFileIo io) {
        var guard = new LogMetadataJournalCodec().decodeGuard(guardBytes);
        var journal = new LogMetadataJournal(directory.resolve(FILE_NAME), guard.identity(), observer, io);
        journal.openChannel();
        try {
            journal.recoverContents(guard.baseline());
            return journal;
        } catch (RuntimeException failure) {
            try {
                journal.close();
            } catch (RuntimeException closeFailure) {
                failure.addSuppressed(closeFailure);
            }
            throw failure;
        }
    }

    DurableLogMetadata metadata() {
        return cursor.metadata();
    }

    /**
     * Publishes a complete new snapshot after segment bytes are already durable.
     */
    void publish(DurableLogMetadata metadata) {
        requireOpen();
        validateProgress(cursor.metadata(), metadata);
        if (cursor.records() == MAX_RECORDS) {
            checkpoint();
        }
        long nextSequence = Math.addExact(cursor.sequence(), 1);
        updateScratch.clear();
        codec.encodeUpdateInto(nextSequence, metadata, updateScratch);
        updateScratch.flip();
        try {
            channel.position(LogMetadataJournalCodec.HEADER_BYTES
                    + (long) cursor.records() * LogMetadataJournalCodec.RECORD_BYTES);
            while (updateScratch.hasRemaining()) {
                int before = updateScratch.position();
                int limit = updateScratch.limit();
                io.write(channel, updateScratch);
                if (updateScratch.position() <= before || updateScratch.limit() != limit) {
                    throw new IOException("metadata write made no progress or changed bounds");
                }
            }
            observer.wrote(LogMetadataJournalCodec.RECORD_BYTES);
            force();
            cursor = new Cursor(nextSequence, metadata, cursor.records() + 1);
        } catch (IOException failure) {
            throw new StorageIoFailure("unable to publish log metadata journal", failure);
        }
    }

    private void checkpoint() {
        close();
        checkpointFile().replace(codec.encodeCheckpoint(identity, cursor.sequence(), cursor.metadata()));
        openChannel();
        cursor = new Cursor(cursor.sequence(), cursor.metadata(), 0);
    }

    private AtomicStorageFile checkpointFile() {
        return new AtomicStorageFile(path,
                nanos -> observer.forced(LogIoObserver.ForceTarget.METADATA, nanos),
                observer::wrote,
                nanos -> observer.forced(LogIoObserver.ForceTarget.DIRECTORY, nanos), io);
    }

    private void openChannel() {
        try {
            channel = FileChannel.open(path, StandardOpenOption.READ, StandardOpenOption.WRITE);
        } catch (IOException failure) {
            throw new StorageIoFailure("unable to open log metadata journal", failure);
        }
    }

    private void recoverContents(DurableLogMetadata baseline) {
        try {
            long length = channel.size();
            if (length < LogMetadataJournalCodec.HEADER_BYTES || length > MAX_BYTES) {
                throw LogRecordCodec.corrupt("metadata journal size outside bounds");
            }
            var checkpoint = codec.decodeCheckpoint(read(0, LogMetadataJournalCodec.HEADER_BYTES));
            if (!identity.equals(checkpoint.identity())) {
                throw LogRecordCodec.corrupt("metadata journal identity mismatch");
            }
            validateProgress(baseline, checkpoint.metadata());
            cursor = new Cursor(checkpoint.sequence(), checkpoint.metadata(), 0);
            long position = LogMetadataJournalCodec.HEADER_BYTES;
            while (position + LogMetadataJournalCodec.RECORD_BYTES <= length) {
                var update = codec.decodeUpdate(read(position, LogMetadataJournalCodec.RECORD_BYTES));
                if (cursor.sequence() == Long.MAX_VALUE || update.sequence() != cursor.sequence() + 1) {
                    throw LogRecordCodec.corrupt("metadata journal sequence discontinuity");
                }
                validateProgress(cursor.metadata(), update.metadata());
                cursor = new Cursor(update.sequence(), update.metadata(), cursor.records() + 1);
                position += LogMetadataJournalCodec.RECORD_BYTES;
            }
            if (position != length) {
                channel.truncate(position);
                force();
                observer.truncated(length - position);
            }
        } catch (IOException failure) {
            throw new StorageIoFailure("unable to recover log metadata journal", failure);
        }
    }

    private byte[] read(long position, int length) throws IOException {
        ByteBuffer bytes = ByteBuffer.allocate(length);
        LogSegment.readFully(channel, bytes, position);
        return bytes.array();
    }

    private static void validateProgress(DurableLogMetadata before, DurableLogMetadata after) {
        if (after.boundaryIndex() < before.boundaryIndex()
                || after.commitIndex() < before.commitIndex()
                || after.boundaryTerm() < before.boundaryTerm()
                || (after.boundaryIndex() == before.boundaryIndex()
                        && after.boundaryTerm() != before.boundaryTerm())) {
            throw LogRecordCodec.corrupt("metadata journal regresses durable progress");
        }
    }

    private void force() throws IOException {
        long started = observer == LogIoObserver.DISABLED ? 0 : System.nanoTime();
        io.force(channel, true);
        if (observer != LogIoObserver.DISABLED) {
            observer.forced(LogIoObserver.ForceTarget.METADATA, System.nanoTime() - started);
        }
    }

    private void requireOpen() {
        if (channel == null) {
            throw new IllegalStateException("log metadata journal is closed");
        }
    }

    /**
     * Releases the retained descriptor without publishing additional metadata.
     */
    @Override
    public void close() {
        FileChannel previous = channel;
        channel = null;
        if (previous != null) {
            try {
                previous.close();
            } catch (IOException failure) {
                throw new StorageIoFailure("unable to close log metadata journal", failure);
            }
        }
    }
}

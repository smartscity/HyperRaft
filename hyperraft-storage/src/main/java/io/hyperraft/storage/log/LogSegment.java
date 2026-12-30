package io.hyperraft.storage.log;

import io.hyperraft.core.log.LogEntry;
import io.hyperraft.storage.file.StorageIoFailure;
import io.hyperraft.storage.file.DurableFileIo;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Owns one contiguous segment and its rebuildable primitive offset/term index.
 *
 * <p>Each operation closes its channel, so an idle replica owns no descriptors.
 * The caller serializes writes; read channels never own a shared cursor.
 */
final class LogSegment {
    private static final int MAX_WRITE_BYTES = 64 * 1024;
    private final DurableFileIo io;
    private final Path path;
    private final long baseIndex;
    private final LogIoObserver observer;
    private volatile int[] offsets = new int[64];
    private volatile long[] terms = new long[64];
    private volatile int count;
    private int logicalEnd = LogRecordCodec.HEADER_BYTES;

    LogSegment(Path path, long baseIndex) {
        this(path, baseIndex, LogIoObserver.DISABLED);
    }

    LogSegment(Path path, long baseIndex, LogIoObserver observer) {
        this(path, baseIndex, observer, DurableFileIo.SYSTEM);
    }

    LogSegment(Path path, long baseIndex, LogIoObserver observer, DurableFileIo io) {
        this.io = io;
        this.path = path;
        this.baseIndex = baseIndex;
        this.observer = observer;
    }

    static LogSegment create(Path path, long baseIndex, LogRecordCodec codec) {
        return create(path, baseIndex, codec, LogIoObserver.DISABLED);
    }

    static LogSegment create(Path path, long baseIndex, LogRecordCodec codec,
                             LogIoObserver observer) {
        return create(path, baseIndex, codec, observer, DurableFileIo.SYSTEM);
    }

    static LogSegment create(Path path, long baseIndex, LogRecordCodec codec,
                             LogIoObserver observer, DurableFileIo io) {
        try {
            Files.createDirectories(path.getParent());
            try (FileChannel channel = FileChannel.open(path, StandardOpenOption.CREATE_NEW,
                    StandardOpenOption.WRITE)) {
                writeHeader(channel, codec, baseIndex, observer, io);
                force(channel, true, observer, io);
            }
            forceDirectory(path.getParent(), observer, io);
            observer.created();
            return new LogSegment(path, baseIndex, observer, io);
        } catch (IOException failure) {
            throw new StorageIoFailure("unable to create log segment " + path, failure);
        }
    }

    private static void writeHeader(FileChannel channel, LogRecordCodec codec, long base,
                                    LogIoObserver observer, DurableFileIo io) throws IOException {
        ByteBuffer header = codec.header(base);
        io.write(channel, header);
        if (header.position() != LogRecordCodec.HEADER_BYTES
                || channel.position() != LogRecordCodec.HEADER_BYTES) {
            throw new IOException("incomplete log segment header");
        }
        observer.wrote(LogRecordCodec.HEADER_BYTES);
    }

    static void forceDirectory(Path directory) throws IOException {
        forceDirectory(directory, LogIoObserver.DISABLED);
    }

    static void forceDirectory(Path directory, LogIoObserver observer) throws IOException {
        forceDirectory(directory, observer, DurableFileIo.SYSTEM);
    }

    static void forceDirectory(Path directory, LogIoObserver observer, DurableFileIo io) throws IOException {
        try (FileChannel channel = FileChannel.open(directory, StandardOpenOption.READ)) {
            force(channel, true, observer, LogIoObserver.ForceTarget.DIRECTORY, io);
        }
    }

    static void force(FileChannel channel, boolean metadata,
                      LogIoObserver observer) throws IOException {
        force(channel, metadata, observer, DurableFileIo.SYSTEM);
    }

    static void force(FileChannel channel, boolean metadata,
                      LogIoObserver observer, DurableFileIo io) throws IOException {
        force(channel, metadata, observer, LogIoObserver.ForceTarget.DATA, io);
    }

    private static void force(FileChannel channel, boolean metadata,
                              LogIoObserver observer, LogIoObserver.ForceTarget target,
                              DurableFileIo io) throws IOException {
        long started = observer == LogIoObserver.DISABLED ? 0 : System.nanoTime();
        io.force(channel, metadata);
        if (observer != LogIoObserver.DISABLED) {
            observer.forced(target, System.nanoTime() - started);
        }
    }

    long baseIndex() {
        return baseIndex;
    }

    long lastIndex() {
        return baseIndex + count - 1;
    }

    int logicalEnd() {
        return logicalEnd;
    }

    int count() {
        return count;
    }

    Path path() {
        return path;
    }

    long term(long index) {
        int slot = position(index);
        return terms[slot];
    }

    int offset(long index) {
        int slot = position(index);
        return offsets[slot];
    }

    private int position(long index) {
        long position = index - baseIndex;
        if (position < 0 || position >= count) {
            throw new IllegalArgumentException("index outside segment");
        }
        return (int) position;
    }

    void index(long index, long term, int offset, int length) {
        if (index != baseIndex + count || offset != logicalEnd) {
            throw LogRecordCodec.corrupt("segment index discontinuity");
        }
        reserve(count + 1);
        offsets[count] = offset;
        terms[count] = term;
        count++;
        logicalEnd = Math.addExact(offset, length);
    }

    /**
     * Validates the whole segment batch, then forces all chunks together before
     * publishing any offsets. The storage owner serializes this append.
     */
    void append(List<LogEntry> entries, LogRecordCodec codec) {
        if (entries.isEmpty()) {
            return;
        }
        int next = logicalEnd;
        long expected = baseIndex + count;
        for (LogEntry entry : entries) {
            if (entry.index() != expected++) {
                throw LogRecordCodec.corrupt("segment append index discontinuity");
            }
            next = Math.addExact(next, codec.encodedLength(entry));
        }
        persist(entries, codec, next - logicalEnd, null);
    }

    /**
     * The journal has validated every entry before staging it. Verify the
     * attachment point independently before touching an existing segment.
     */
    void appendPrepared(List<LogEntry> entries, LogRecordCodec codec, CheckpointImage image, int bytes) {
        if (entries.getFirst().index() != baseIndex + count) {
            throw LogRecordCodec.corrupt("checkpoint segment discontinuity");
        }
        persist(entries, codec, bytes, image);
    }

    /**
     * Forces a new segment's header with its complete payload. The new name
     * must also be durable before the caller can publish the checkpoint.
     * Existing segment offsets remain valid until all writes succeed.
     */
    void rollover(RolloverBatch batch, LogRecordCodec codec, SegmentTarget target) {
        boolean create = target != SegmentTarget.EXTEND;
        if (batch.prefix().getFirst().index() != baseIndex + count || create && count != 0) {
            throw LogRecordCodec.corrupt("rollover attachment mismatch");
        }
        int next = Math.addExact(logicalEnd, batch.bytes());
        try {
            try (FileChannel channel = target.open(path)) {
                if (target == SegmentTarget.RESERVED && channel.size() != 0) {
                    throw new IOException("reserved segment is no longer empty");
                }
                if (create) {
                    writeHeader(channel, codec, baseIndex, observer, io);
                }
                channel.position(logicalEnd);
                batch.image().writeTo(channel, io);
                if (!batch.incoming().isEmpty()) {
                    writeRecords(channel, batch.incoming(), codec, batch.bytes() - batch.imageBytes());
                }
                if (channel.position() != next) {
                    throw new IOException("incomplete rollover write");
                }
                observer.wrote(batch.bytes());
                force(channel, create, observer, io);
            }
            if (create) {
                forceDirectory(path.getParent(), observer, io);
                observer.created();
            }
        } catch (IOException failure) {
            throw new StorageIoFailure("unable to persist rollover " + path, failure);
        }
        install(batch.image(), batch.prefix(), codec, batch.incoming().size());
        indexRecords(batch.incoming(), codec);
        verifyEnd(next);
    }

    /**
     * Both encodings share exactly one data force before offset publication.
     */
    private void persist(List<LogEntry> entries, LogRecordCodec codec, int writtenBytes, CheckpointImage image) {
        int next = Math.addExact(logicalEnd, writtenBytes);
        try (FileChannel channel = FileChannel.open(path, StandardOpenOption.WRITE)) {
            channel.position(logicalEnd);
            if (image == null) {
                writeRecords(channel, entries, codec, writtenBytes);
            } else {
                image.writeTo(channel, io);
            }
            observer.wrote(writtenBytes);
            force(channel, false, observer, io);
        } catch (IOException failure) {
            throw new StorageIoFailure("unable to append log segment " + path, failure);
        }
        install(image, entries, codec, 0);
        verifyEnd(next);
    }

    /**
     * Reserve once for the whole forced batch. An existing reader can use
     * either copy of the old prefix. The volatile count publishes the new
     * offsets and terms together before the journal changes generation.
     */
    private void install(CheckpointImage image, List<LogEntry> entries, LogRecordCodec codec, int attached) {
        int first = count;
        int end = Math.addExact(first, entries.size());
        reserve(Math.addExact(end, attached));
        if (image == null || image.index() == null) {
            indexRecords(entries, codec);
            return;
        }
        int next = Math.addExact(logicalEnd, image.bytesFor(entries));
        image.index().copyTo(offsets, terms, first, logicalEnd, entries.size());
        logicalEnd = next;
        count = end;
    }

    private void reserve(int required) {
        if (required > offsets.length) {
            int capacity = Math.max(required, offsets.length * 2);
            offsets = Arrays.copyOf(offsets, capacity);
            terms = Arrays.copyOf(terms, capacity);
        }
    }

    private void indexRecords(List<LogEntry> entries, LogRecordCodec codec) {
        for (LogEntry entry : entries) {
            index(entry.index(), entry.term(), logicalEnd, codec.encodedLength(entry));
        }
    }

    private void verifyEnd(int next) {
        if (logicalEnd != next) {
            throw new IllegalStateException("segment append length mismatch");
        }
    }

    /**
     * Coalesces complete records in a single operation-local buffer. Each v1
     * record fits even at the maximum payload size.
     */
    private void writeRecords(FileChannel channel, List<LogEntry> entries,
                              LogRecordCodec codec, int writtenBytes) throws IOException {
        ByteBuffer chunk = ByteBuffer.allocate(Math.min(writtenBytes, MAX_WRITE_BYTES));
        for (LogEntry entry : entries) {
            if (chunk.remaining() < codec.encodedLength(entry)) {
                writeChunk(channel, chunk);
                chunk.clear();
            }
            codec.encodeInto(entry, chunk);
        }
        writeChunk(channel, chunk);
    }

    private void writeChunk(FileChannel channel, ByteBuffer chunk) throws IOException {
        int expected = chunk.position();
        io.write(channel, chunk.flip());
        if (chunk.position() != expected) {
            throw new IOException("incomplete log segment write");
        }
    }

    LogEntry read(long index, LogRecordCodec codec) {
        return readRange(index, index, codec).getFirst();
    }

    /**
     * Reads one contiguous range with one channel and one positional file read.
     */
    List<LogEntry> readRange(long from, long to, LogRecordCodec codec) {
        int start = offset(from);
        int end = to == lastIndex() ? logicalEnd : offsets[position(to) + 1];
        try (FileChannel channel = FileChannel.open(path, StandardOpenOption.READ)) {
            ByteBuffer records = ByteBuffer.allocate(end - start);
            readFully(channel, records, start);
            records.flip();
            ArrayList<LogEntry> decoded = new ArrayList<>(Math.toIntExact(to - from + 1));
            for (long index = from; index <= to; index++) {
                int offset = records.position();
                if (records.remaining() < LogRecordCodec.RECORD_HEADER_BYTES) {
                    throw LogRecordCodec.corrupt("truncated indexed record");
                }
                LogRecordCodec.RecordHeader header = codec.parseHeader(
                        records.slice(offset, LogRecordCodec.RECORD_HEADER_BYTES));
                if (header.index() != index || header.term() != term(index)
                        || header.totalBytes() > records.remaining()) {
                    throw LogRecordCodec.corrupt("indexed record mismatch");
                }
                decoded.add(codec.decode(records.slice(offset, header.totalBytes()), header));
                records.position(offset + header.totalBytes());
            }
            if (records.hasRemaining()) {
                throw LogRecordCodec.corrupt("indexed record length mismatch");
            }
            return List.copyOf(decoded);
        } catch (IOException failure) {
            throw new StorageIoFailure("unable to read log segment " + path, failure);
        }
    }

    void truncateAfter(long index) {
        int retained = Math.toIntExact(index - baseIndex + 1);
        if (retained < 0 || retained > count) {
            throw new IllegalArgumentException("invalid segment truncate boundary");
        }
        int length = retained == count ? logicalEnd
                : retained == 0 ? LogRecordCodec.HEADER_BYTES : offsets[retained];
        try (FileChannel channel = FileChannel.open(path, StandardOpenOption.WRITE)) {
            channel.truncate(length);
            force(channel, true, observer, io);
            observer.truncated(logicalEnd - length);
        } catch (IOException failure) {
            throw new StorageIoFailure("unable to truncate log segment " + path, failure);
        }
        count = retained;
        logicalEnd = length;
    }

    void delete() {
        try {
            if (Files.deleteIfExists(path)) {
                observer.truncated(logicalEnd);
            }
        } catch (IOException failure) {
            throw new StorageIoFailure("unable to delete log segment " + path, failure);
        }
    }

    static void writeFully(FileChannel channel, ByteBuffer bytes) throws IOException {
        while (bytes.hasRemaining()) {
            channel.write(bytes);
        }
    }

    static void readFully(FileChannel channel, ByteBuffer bytes, long position) throws IOException {
        while (bytes.hasRemaining()) {
            int count = channel.read(bytes, position + bytes.position());
            if (count < 0) {
                throw LogRecordCodec.corrupt("truncated record");
            }
        }
    }
}

package io.hyperraft.storage.log;

import io.hyperraft.core.log.LogEntry;
import io.hyperraft.storage.file.AtomicStorageFile;
import io.hyperraft.storage.file.DurableFileIo;
import io.hyperraft.storage.file.StorageIoFailure;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.LongSupplier;

/**
 * Owns a bounded, replica-local v2 publication file. The storage owner
 * serializes all access and alone decides which prefix may be committed.
 *
 * <p>Channels live for one operation. A failed mutation requires recovery.
 * Every successful frame has one forced descriptor and immutable record bytes.
 */
final class PublicationJournal {
    private final Path path;
    private final AtomicStorageFile file;
    private final LogIoObserver observer;
    private final DurableFileIo io;
    private JournalHeader header;
    private JournalWatermark current;
    private List<LogEntry> recovered = List.of();
    private long lastTerm;
    private boolean failed;

    private PublicationJournal(Path path, AtomicStorageFile file, LogIoObserver observer, DurableFileIo io) {
        this.path = path;
        this.file = file;
        this.observer = LogIoObserver.safe(observer);
        this.io = io;
    }

    /**
     * Probes only the magic. An unknown version with this magic must go through
     * the journal reader, which rejects it before segment recovery.
     */
    static boolean isJournal(Path path) {
        if (Files.notExists(path)) {
            return false;
        }
        try (FileChannel channel = FileChannel.open(path, StandardOpenOption.READ)) {
            if (channel.size() < Integer.BYTES) {
                return false;
            }
            ByteBuffer magic = ByteBuffer.allocate(Integer.BYTES);
            LogSegment.readFully(channel, magic, 0);
            return magic.getInt(0) == JournalHeader.MAGIC;
        } catch (IOException failure) {
            throw new StorageIoFailure("unable to inspect publication journal", failure);
        }
    }

    /**
     * Creates the first durable checkpoint after the owner has checked that the
     * replica has no prior history. Existing metadata must never be replaced here.
     */
    static PublicationJournal create(Path path, AtomicStorageFile file, LogIoObserver observer,
                                     DurableFileIo io, DurableLogMetadata base) {
        if (!Files.notExists(path)) {
            throw new IllegalStateException("journal creation requires absent metadata");
        }
        PublicationJournal journal = new PublicationJournal(path, file, observer, io);
        journal.replace(new JournalHeader(ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE), base));
        return journal;
    }

    /**
     * Validates both descriptors and the entire referenced history before
     * trimming any orphan bytes or exposing recovered progress.
     */
    static PublicationJournal open(Path path, AtomicStorageFile file, LogIoObserver observer, DurableFileIo io) {
        PublicationJournal journal = new PublicationJournal(path, file, observer, io);
        try (FileChannel channel = FileChannel.open(path, StandardOpenOption.READ, StandardOpenOption.WRITE)) {
            long length = channel.size();
            if (length < JournalHeader.BYTES || length > JournalWatermark.MAX_BYTES) {
                throw LogRecordCodec.corrupt("invalid journal length");
            }
            ByteBuffer bytes = ByteBuffer.allocate((int) length);
            LogSegment.readFully(channel, bytes, 0);
            journal.replay(bytes.flip());
            int end = journal.current.end();
            if (length > end) {
                channel.truncate(end);
                journal.observer.truncated(length - end);
            }
            if (length > JournalHeader.BYTES) {
                journal.force(channel, LogIoObserver.ForceTarget.METADATA);
            }
            // A process crash can leave a completed checkpoint rename visible
            // even if the directory force did not finish before the crash.
            LogSegment.forceDirectory(path.getParent(), journal.observer, io);
            return journal;
        } catch (IOException failure) {
            throw new StorageIoFailure("unable to recover publication journal", failure);
        }
    }

    /**
     * Reconstructs the bounded overlay and compares both retained positions with
     * actual frame boundaries, including an initially empty generation.
     */
    private void replay(ByteBuffer bytes) {
        header = JournalHeader.decode(bytes);
        JournalWatermark.Pair pair = JournalWatermark.Pair.decode(bytes, header);
        current = JournalWatermark.initial(header);
        lastTerm = base().boundaryTerm();
        bytes.position(JournalHeader.BYTES).limit(pair.current().end());
        List<LogEntry> tail = new ArrayList<>();
        while (current.sequence() < pair.current().sequence()) {
            int next = current.sequence() + 1;
            JournalFrame frame = JournalFrame.decode(bytes, header, next, JournalWatermark.MAX_ENTRIES - tail.size());
            lastTerm = frame.validate(latest(), lastTerm);
            current = new JournalWatermark(next, bytes.position(), frame.after());
            pair.verify(current);
            tail.addAll(frame.entries());
        }
        if (bytes.hasRemaining()) {
            throw LogRecordCodec.corrupt("journal descriptor extends beyond final frame");
        }
        recovered = List.copyOf(tail);
    }

    /**
     * Returns the durable bounds of the independent segment checkpoint.
     */
    DurableLogMetadata base() {
        return header.base();
    }

    /**
     * Returns the most recently published full logical bounds.
     */
    DurableLogMetadata latest() {
        return current.latest();
    }

    /**
     * Transfers the recovered immutable suffix once, releasing the journal's reference.
     */
    List<LogEntry> recovered() {
        List<LogEntry> result = recovered;
        recovered = List.of();
        return result;
    }

    /**
     * Tests the entry, frame and encoded byte budgets for one more publication.
     */
    boolean fits(List<LogEntry> entries) {
        return current.fits(header, entries.size(), JournalFrame.encodedBytes(entries));
    }

    /**
     * Forces a frame and its alternating descriptor together. A commit-only
     * change has no records and still consumes one sequence and frame header.
     */
    void append(List<LogEntry> entries, DurableLogMetadata after) {
        append(entries, after, null);
    }

    /**
     * Optionally prepares the encoded records for this generation. The
     * in-memory copy never certifies an entry or changes the force boundary.
     */
    void append(List<LogEntry> entries, DurableLogMetadata after, CheckpointImage image) {
        publish(entries, after, image, prepare(entries));
    }

    /**
     * Leave the qualification window open while encoding the records.
     * The single sample still excludes the entire incoming batch.
     */
    DurableLogMetadata appendQualified(List<LogEntry> entries, DurableLogMetadata before,
                                       LongSupplier eligible, CheckpointImage image) {
        ByteBuffer records = prepare(entries);
        var after = LogLayout.qualifiedBounds(entries, before, eligible);
        publish(entries, after, image, records);
        return after;
    }

    private ByteBuffer prepare(List<LogEntry> entries) {
        checkHealthy();
        int size = JournalFrame.encodedBytes(entries);
        if (!current.fits(header, entries.size(), size)) {
            throw new IllegalArgumentException("journal capacity exceeded");
        }
        return JournalFrame.prepare(entries, size);
    }

    private void publish(List<LogEntry> entries, DurableLogMetadata after, CheckpointImage image,
                         ByteBuffer records) {
        int size = records.capacity();
        JournalFrame frame = new JournalFrame(entries, after);
        long term = frame.validate(latest(), lastTerm);
        JournalWatermark next = new JournalWatermark(current.sequence() + 1, current.end() + size, after);
        ByteBuffer bytes = frame.seal(header, next.sequence(), records);
        if (image != null) {
            frame.stage(bytes, image);
        }
        int slot = next.sequence() % 2;
        ByteBuffer descriptor = next.encode(header, slot);
        try (FileChannel channel = FileChannel.open(path, StandardOpenOption.WRITE)) {
            if (channel.size() != current.end()) {
                throw LogRecordCodec.corrupt("publication journal size changed");
            }
            write(channel, current.end(), bytes);
            write(channel, JournalWatermark.offset(slot), descriptor);
            force(channel, entries.isEmpty() ? LogIoObserver.ForceTarget.METADATA : LogIoObserver.ForceTarget.DATA);
        } catch (IOException failure) {
            failed = true;
            throw new StorageIoFailure("unable to append publication journal", failure);
        } catch (RuntimeException | Error failure) {
            failed = true;
            throw failure;
        }
        current = next;
        lastTerm = term;
    }

    /**
     * Publishes an independently durable checkpoint or a destructive-operation
     * fence. The owner must have forced all referenced segments first.
     */
    void reset(DurableLogMetadata base) {
        checkHealthy();
        if (base.boundaryIndex() < latest().boundaryIndex() || base.commitIndex() < latest().commitIndex()
                || (base.boundaryIndex() == latest().boundaryIndex() && base.boundaryTerm() != latest().boundaryTerm())) {
            throw new IllegalArgumentException("journal checkpoint regression");
        }
        replace(new JournalHeader(Math.incrementExact(header.generation()), base));
    }

    /**
     * Starts a generation only after atomic replacement and parent directory force.
     */
    private void replace(JournalHeader checkpoint) {
        try {
            file.replace(checkpoint.encode());
        } catch (RuntimeException | Error failure) {
            failed = true;
            throw failure;
        }
        header = checkpoint;
        current = JournalWatermark.initial(header);
        lastTerm = checkpoint.base().boundaryTerm();
        recovered = List.of();
    }

    /**
     * Requires the adapter to consume every byte of the requested write.
     */
    private void write(FileChannel channel, int offset, ByteBuffer bytes) throws IOException {
        int length = bytes.remaining();
        channel.position(offset);
        io.write(channel, bytes);
        if (bytes.position() != length || channel.position() != (long) offset + length) {
            throw new IOException("incomplete publication journal write");
        }
        observer.wrote(length);
    }

    /**
     * Accounts for the single force only after it returns successfully.
     */
    private void force(FileChannel channel, LogIoObserver.ForceTarget target) throws IOException {
        long started = observer == LogIoObserver.DISABLED ? 0 : System.nanoTime();
        io.force(channel, true);
        if (observer != LogIoObserver.DISABLED) {
            observer.forced(target, System.nanoTime() - started);
        }
    }

    /**
     * Prevents a subsequent write from reusing a possibly published sequence.
     */
    private void checkHealthy() {
        if (failed) {
            throw new IllegalStateException("publication journal requires recovery");
        }
    }
}

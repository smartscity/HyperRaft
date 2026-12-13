package io.hyperraft.storage.log;

import io.hyperraft.core.log.LogEntry;
import io.hyperraft.core.log.LogEntryKind;
import io.hyperraft.storage.file.AtomicStorageFile;
import io.hyperraft.storage.file.DurableFileIo;
import io.hyperraft.storage.file.StorageIoFailure;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Exercises the file publication boundary with real channels and explicitly
 * interrupted writes, independently of the storage owner's checkpoint policy.
 */
class PublicationJournalTest {
    private static final DurableLogMetadata EMPTY = DurableLogMetadata.empty();

    @Test
    void mixedFramesUseOneForceEachAndRecoveryTransfersRecordsOnce(@TempDir Path root) throws IOException {
        Path path = root.resolve("log.meta");
        assertFalse(PublicationJournal.isJournal(path));
        var forces = new ArrayList<LogIoObserver.ForceTarget>();
        var observer = new LogIoObserver() {
            @Override
            public void forced(ForceTarget target, long durationNanos) {
                forces.add(target);
            }
        };
        var journal = PublicationJournal.create(path, new AtomicStorageFile(path), observer, DurableFileIo.SYSTEM, EMPTY);
        assertTrue(PublicationJournal.isJournal(path));
        assertThrows(IllegalStateException.class, () -> DurableLogMetadata.load(new AtomicStorageFile(path)));
        assertThrows(IllegalStateException.class, () -> create(path));
        List<LogEntry> entries = List.of(entry(1), new LogEntry(2, 2, LogEntryKind.NO_OP, new byte[0]),
                new LogEntry(3, 2, LogEntryKind.CONFIGURATION, new byte[] {7}));
        journal.append(entries.subList(0, 2), bounds(2, 0));
        byte[] prefix = Files.readAllBytes(path);
        journal.append(List.of(), bounds(2, 1));
        journal.append(entries.subList(2, 3), bounds(3, 2));
        assertEquals(List.of(LogIoObserver.ForceTarget.DATA, LogIoObserver.ForceTarget.METADATA,
                LogIoObserver.ForceTarget.DATA), forces);
        assertArrayEquals(Arrays.copyOfRange(prefix, JournalHeader.BYTES, prefix.length),
                Arrays.copyOfRange(Files.readAllBytes(path), JournalHeader.BYTES, prefix.length));
        var restored = PublicationJournal.open(path, new AtomicStorageFile(path), observer, DurableFileIo.SYSTEM);
        assertEquals(List.of(LogIoObserver.ForceTarget.METADATA, LogIoObserver.ForceTarget.DIRECTORY),
                forces.subList(3, forces.size()));
        assertEquals(EMPTY, restored.base());
        assertEquals(bounds(3, 2), restored.latest());
        assertEquals(entries, restored.recovered());
        assertEquals(List.of(), restored.recovered());
        restored.reset(bounds(3, 2));
        assertEquals(JournalHeader.BYTES, Files.size(path));
        assertEquals(bounds(3, 2), open(path).base());
        assertThrows(IllegalArgumentException.class, () -> restored.reset(bounds(3, 1)));
        assertEquals(List.of(), open(path).recovered());
    }

    @Test
    void onlyBytesBeyondIntactDescriptorsMayBeDiscarded(@TempDir Path root) throws IOException {
        Path path = root.resolve("log.meta");
        var journal = create(path);
        journal.append(List.of(entry(1)), bounds(1, 1));
        byte[] first = Files.readAllBytes(path);
        journal.append(List.of(entry(2)), bounds(2, 2));
        byte[] second = Files.readAllBytes(path);
        System.arraycopy(first, 0, second, 0, JournalHeader.BYTES);
        Files.write(path, second);
        assertEquals(bounds(1, 1), open(path).latest());
        assertArrayEquals(first, Files.readAllBytes(path));
    }

    @Test
    void headerEitherDescriptorAndEveryReferencedByteRemainAuthoritative(@TempDir Path root) throws IOException {
        Path path = root.resolve("log.meta");
        var journal = create(path);
        journal.append(List.of(entry(1)), bounds(1, 0));
        int firstEnd = Math.toIntExact(Files.size(path));
        journal.append(List.of(), bounds(1, 1));
        byte[] valid = Files.readAllBytes(path);
        for (int offset : new int[] {0, 4, JournalWatermark.offset(0), JournalWatermark.offset(1),
                JournalHeader.BYTES, firstEnd - 1, firstEnd, valid.length - 1}) {
            byte[] broken = valid.clone();
            broken[offset] ^= 1;
            Files.write(path, broken);
            assertThrows(LogCorruptionFailure.class, () -> open(path));
            assertArrayEquals(broken, Files.readAllBytes(path));
        }
        for (int length : new int[] {0, JournalHeader.BYTES - 1, JournalHeader.BYTES, firstEnd, valid.length - 1}) {
            Files.write(path, Arrays.copyOf(valid, length));
            assertThrows(LogCorruptionFailure.class, () -> open(path));
        }
    }

    @Test
    void validSlotChecksumCannotHideWrongGenerationOrFrameEnd(@TempDir Path root) throws IOException {
        Path path = root.resolve("log.meta");
        var journal = create(path);
        journal.append(List.of(entry(1)), bounds(1, 0));
        journal.append(List.of(), bounds(1, 1));
        ByteBuffer valid = ByteBuffer.wrap(Files.readAllBytes(path));
        JournalHeader header = JournalHeader.decode(valid);
        var previous = JournalWatermark.decode(valid, header, 1);
        var earlierEnd = new JournalWatermark(1, previous.end() - 1, previous.latest());
        var wrongBounds = new JournalWatermark(1, previous.end(), bounds(1, 1));
        var future = new JournalHeader(header.generation() + 1, EMPTY);
        for (var page : List.of(earlierEnd.encode(header, 1), wrongBounds.encode(header, 1),
                previous.encode(future, 1), JournalWatermark.initial(header).encode(header, 1))) {
            valid.position(JournalWatermark.offset(1));
            valid.put(page);
            Files.write(path, valid.array());
            assertThrows(LogCorruptionFailure.class, () -> open(path));
        }
    }

    @Test
    void shortWritesAndForceFailurePoisonTheWriterUntilRecovery(@TempDir Path root) {
        for (int step = 1; step <= 3; step++) {
            Path path = root.resolve("log-" + step);
            var journal = PublicationJournal.create(path, new AtomicStorageFile(path), LogIoObserver.DISABLED,
                    new InterruptPublication(step), EMPTY);
            assertThrows(StorageIoFailure.class, () -> journal.append(List.of(entry(1)), bounds(1, 0)));
            assertEquals(EMPTY, journal.latest());
            assertThrows(IllegalStateException.class, () -> journal.append(List.of(entry(1)), bounds(1, 0)));
            assertThrows(IllegalStateException.class, () -> journal.reset(EMPTY));
            if (step == 2) {
                assertThrows(LogCorruptionFailure.class, () -> open(path));
            } else {
                assertEquals(step == 1 ? EMPTY : bounds(1, 0), open(path).latest());
            }
        }
    }

    @Test
    void exactByteEntryAndFrameLimitsAreIndependent(@TempDir Path root) {
        var full = create(root.resolve("full"));
        List<LogEntry> batch = new ArrayList<>();
        for (int i = 1; i <= 31; i++) {
            batch.add(new LogEntry(i, 1, new byte[32768]));
        }
        int lastBytes = 1024 * 1024 - JournalFrame.encodedBytes(batch) - LogRecordCodec.RECORD_OVERHEAD;
        batch.add(new LogEntry(32, 1, new byte[lastBytes + 1]));
        assertFalse(full.fits(batch));
        batch.set(31, new LogEntry(32, 1, new byte[lastBytes]));
        assertTrue(full.fits(batch));
        full.append(batch, bounds(32, 0));
        assertFalse(full.fits(List.of()));
        assertThrows(IllegalArgumentException.class, () -> full.append(List.of(), bounds(32, 1)));
        assertEquals(batch, open(root.resolve("full")).recovered());

        var many = create(root.resolve("many"));
        var entries = IntStream.rangeClosed(1, 8192).mapToObj(PublicationJournalTest::entry).toList();
        assertTrue(many.fits(entries));
        many.append(entries, bounds(8192, 0));
        assertFalse(many.fits(List.of(entry(8193))));
        assertTrue(many.fits(List.of()));
        many.append(List.of(), bounds(8192, 1));
        assertEquals(entries, open(root.resolve("many")).recovered());
        var maxFrames = new JournalWatermark(8192, JournalHeader.BYTES + 8192 * 48, bounds(8192, 8191));
        assertFalse(maxFrames.fits(new JournalHeader(1, bounds(8192, 0)), 0, 48));
    }

    private static PublicationJournal create(Path path) {
        return PublicationJournal.create(path, new AtomicStorageFile(path), LogIoObserver.DISABLED,
                DurableFileIo.SYSTEM, EMPTY);
    }

    private static PublicationJournal open(Path path) {
        return PublicationJournal.open(path, new AtomicStorageFile(path), LogIoObserver.DISABLED, DurableFileIo.SYSTEM);
    }

    private static DurableLogMetadata bounds(long last, long commit) {
        return new DurableLogMetadata(0, 0, last, commit);
    }

    private static LogEntry entry(int index) {
        return new LogEntry(index, 1, new byte[] {(byte) index});
    }

    /**
     * Leaves an actual short frame, a torn descriptor, or a complete but
     * unforced publication on the channel at the selected step.
     */
    private static final class InterruptPublication implements DurableFileIo {
        private final int step;
        private int writes;

        private InterruptPublication(int step) {
            this.step = step;
        }

        @Override
        public void write(FileChannel channel, ByteBuffer bytes) throws IOException {
            if (++writes == step) {
                bytes.limit(bytes.limit() / 2);
            }
            DurableFileIo.SYSTEM.write(channel, bytes);
        }

        @Override
        public void force(FileChannel channel, boolean metadata) throws IOException {
            assertTrue(metadata);
            throw new IOException("injected journal force failure");
        }
    }
}

package io.hyperraft.storage.log;

import static io.hyperraft.storage.log.LogIoObserver.ForceTarget.*;
import static org.junit.jupiter.api.Assertions.*;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.storage.file.DurableFileIo;
import io.hyperraft.storage.file.ReplicaStorageDirectory;
import io.hyperraft.storage.file.StorageIoFailure;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.WritableByteChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.LongStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Force ordering and recovery at a real V2 generation boundary. A killed
 * child exercises process interruption separately from reported I/O errors.
 */
@ResourceLock(Resources.SYSTEM_PROPERTIES)
class JournalRolloverTest {
    private static final NodeId NODE = new NodeId("wal");
    private static final GroupId GROUP = new GroupId("handoff");
    private static final int END = JournalWatermark.MAX_ENTRIES;
    private static final int CAPACITY = 4 * 1024 * 1024;
    private final List<LogIoObserver.ForceTarget> calls = new ArrayList<>();
    private String previous;

    @TempDir
    Path root;

    @BeforeEach
    void start() {
        previous = System.setProperty(LogOpening.JOURNAL_OPTION, "true");
    }

    @AfterEach
    void stop() {
        if (previous == null) {
            System.clearProperty(LogOpening.JOURNAL_OPTION);
        } else {
            System.setProperty(LogOpening.JOURNAL_OPTION, previous);
        }
    }

    private FileLogStorage log() {
        return new FileLogStorage(root, NODE, GROUP, CAPACITY, new LogIoObserver() {
            @Override
            public void forced(ForceTarget target, long nanos) {
                calls.add(target);
            }
        });
    }

    private static List<LogEntry> entries(int first, int last) {
        return LongStream.rangeClosed(first, last)
                .mapToObj(i -> new LogEntry(i, 1, new byte[] {(byte) i})).toList();
    }

    @Test
    void rolloverSealsOnePriorQualificationAfterDataAndPreservesTheNextGeneration() throws IOException {
        var log = log();
        var samples = new AtomicInteger();
        for (int turn = 0; turn < 2; turn++) {
            int base = turn * (END + 32);
            int old = base + END;
            log.replaceSuffix(base, entries(base + 1, old), old - 1);
            calls.clear();
            log.appendAtPublication(entries(old + 1, old + 32), () -> {
                assertEquals(base == 0 ? List.of(DATA, DIRECTORY) : List.of(DATA), calls);
                assertEquals(old, log.lastIndex());
                assertEquals(old - 1, log.commitIndex());
                samples.incrementAndGet();
                return old;
            });
            assertEquals(base == 0 ? List.of(DATA, DIRECTORY, METADATA, DIRECTORY)
                    : List.of(DATA, METADATA, DIRECTORY), calls);
            assertEquals(JournalHeader.BYTES, Files.size(
                    ReplicaStorageDirectory.at(root, NODE, GROUP).path().resolve("log.meta")));
            assertEquals(old, log.commitIndex());
            assertEquals(old + 32, log.lastIndex());
        }
        assertEquals(2, samples.get());
        var restarted = log();
        assertEquals(2 * END + 32, restarted.commitIndex());
        assertEquals(entries(1, 2 * END + 64), restarted.entries(1, 2 * END + 64));
    }

    @Test
    void mixedTermsRebaseAfterTruncateAndCrossTwoGenerations() {
        var log = log();
        log.append(entries(1, 39));
        log.truncateSuffix(17);
        var all = new ArrayList<>(entries(1, 17));
        for (int round = 0; round < 2; round++) {
            int first = all.size() + 1;
            var records = LongStream.rangeClosed(first, first + END + 6)
                    .mapToObj(i -> new LogEntry(i, 2 + i / 23, new byte[(int) (i % 57 + 1)]))
                    .toList();
            all.addAll(records);
            for (int from = 0; from < END; from += 127) {
                log.append(records.subList(from, Math.min(END, from + 127)));
            }
            log.append(records.subList(END, records.size()));
            for (int i = first; i <= all.size(); i += 37) {
                assertEquals(all.get(i - 1).term(), log.term(i));
                assertEquals(List.of(all.get(i - 1)), log.entries(i, i));
            }
            assertEquals(all, log.entries(1, all.size()));
        }
        assertEquals(all, log().entries(1, all.size()));
    }

    @Test
    void imageDropsOnlyTheScratchIndexWhenPagesNeedItsBudget() {
        var image = new CheckpointImage(0);
        var codec = new LogRecordCodec();
        for (int i = 1; i <= 31; i++) {
            var entry = new LogEntry(i, 3, new byte[32768]);
            image.stage(List.of(entry), codec.encode(entry));
            assertEquals(i < 28, image.index() != null);
        }
    }

    @Test
    void partialPageResumesInsideAPageAndRejectsZeroProgress() throws IOException {
        var page = ByteBuffer.wrap(new byte[] {1, 2, 3, 4, 5, 6});
        var bytes = ByteBuffer.allocate(6);
        var target = new WritableByteChannel() {
            @Override
            public int write(ByteBuffer chunk) {
                int start = bytes.position();
                while (chunk.hasRemaining() && bytes.hasRemaining() && bytes.position() - start < 2) {
                    bytes.put(chunk.get());
                }
                return bytes.position() - start;
            }

            @Override
            public boolean isOpen() {
                return true;
            }

            @Override
            public void close() {
                // No resource is owned by this in-memory channel.
            }
        };
        CheckpointImage.writePage(target, page);
        assertArrayEquals(page.array(), bytes.array());
        assertThrows(IOException.class, () -> CheckpointImage.writePage(target, page.rewind()));
    }

    private Path reserve(FileLogStorage log) throws IOException {
        log.append(entries(1, 2100));
        calls.clear();
        log.append(entries(2101, 2102));
        assertEquals(List.of(DATA), calls);
        Path path = ReplicaStorageDirectory.at(root, NODE, GROUP).path()
                .resolve("segments/00000000000000000001.log");
        assertEquals(0, Files.size(path));
        return path;
    }

    @Test
    void orphanReservationIsDiscardedAndJournalRemainsAuthoritative() throws IOException {
        var log = log();
        Path file = reserve(log);
        log.commit(2100);
        var reopened = log();
        assertFalse(Files.exists(file));
        assertEquals(2100, reopened.commitIndex());
        assertEquals(entries(1, 2102), reopened.entries(1, 2102));
    }

    @Test
    void reservedRolloverForcesBothFileAndDirectoryBeforeTheNewJournal() throws IOException {
        var log = log();
        Path file = reserve(log);
        log.append(entries(2103, END));
        calls.clear();
        log.appendAtPublication(entries(END + 1, END + 32), () -> {
            assertEquals(List.of(DATA, DIRECTORY), calls);
            return END;
        });
        assertEquals(List.of(DATA, DIRECTORY, METADATA, DIRECTORY), calls);
        assertTrue(Files.size(file) > 0);
        var reopened = log();
        assertEquals(END, reopened.commitIndex());
        assertEquals(entries(1, END + 32), reopened.entries(1, END + 32));
    }

    @Test
    void structuralCheckpointConsumesReservationBeforeTruncating() throws IOException {
        var log = log();
        reserve(log);
        log.truncateSuffix(17);
        log.append(entries(18, 25));
        assertEquals(entries(1, 25), log().entries(1, 25));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void changedReservationStopsOwnerAndNeverReplacesTheJournal(boolean remove) throws IOException {
        var log = log();
        Path file = reserve(log);
        if (remove) {
            Files.delete(file);
        } else {
            Files.write(file, new byte[] {1});
        }
        assertThrows(StorageIoFailure.class, () -> log.truncateSuffix(11));
        assertThrows(IllegalStateException.class, () -> log.commit(10));
        assertEquals(entries(1, 2102), log().entries(1, 2102));
    }

    @Test
    void aFullByteBudgetPublishesTheStandaloneCommitInTheCheckpoint() {
        var log = log();
        var records = new ArrayList<LogEntry>();
        for (int i = 1; i <= 31; i++) {
            records.add(new LogEntry(i, 1, new byte[32768]));
        }
        int size = 1024 * 1024 - JournalFrame.encodedBytes(records) - LogRecordCodec.RECORD_OVERHEAD;
        records.add(new LogEntry(32, 1, new byte[size]));
        log.append(records);
        calls.clear();
        log.commit(32);
        assertEquals(List.of(DATA, DIRECTORY, METADATA, DIRECTORY), calls);
        assertEquals(records, log.entries(1, 32));
        var recovered = log();
        assertEquals(32, recovered.commitIndex());
        assertEquals(records, recovered.entries(1, 32));
    }

    @Test
    void aRejectedNewTailCannotBecomeDurableThroughTheSupplier() {
        var log = log();
        log.replaceSuffix(0, entries(1, END), END - 1);
        assertThrows(IllegalArgumentException.class,
                () -> log.appendAtPublication(entries(END + 1, END + 2), () -> END + 1));
        assertThrows(IllegalStateException.class, () -> log.commit(END));
        var recovered = log();
        assertEquals(END - 1, recovered.commitIndex());
        assertEquals(END, recovered.lastIndex());
        recovered.truncateSuffix(END - 1);
        assertEquals(END - 1, log().lastIndex());
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2, 3, 4})
    void failedForcePoisonsTheOwnerAndReopenSelectsOnlyACompleteHistory(int point) {
        var io = new Fault();
        var log = full(root, io);
        io.arm(point);
        assertThrows(StorageIoFailure.class,
                () -> log.replaceSuffix(END, entries(END + 1, END + 32), END + 32));
        assertThrows(IllegalStateException.class, () -> log.commit(END));
        verifyRecovered(point);
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2, 3, 4})
    void interruptedWorkerCannotPublishMixedGenerations(int point) throws Exception {
        Path out = root.resolve("child.log");
        var child = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-XX:ActiveProcessorCount=1", "-Xmx128m", "-D" + LogOpening.JOURNAL_OPTION + "=true",
                "-cp", System.getProperty("hyperraft.test.classpath"), Crash.class.getName(),
                root.toString(), String.valueOf(point))
                .redirectErrorStream(true).redirectOutput(out.toFile()).start();
        try {
            assertTrue(child.waitFor(20, TimeUnit.SECONDS));
            assertEquals(81, child.exitValue(), Files.readString(out));
        } finally {
            if (child.isAlive()) {
                child.destroyForcibly().waitFor(10, TimeUnit.SECONDS);
            }
        }
        verifyRecovered(point);
    }

    private void verifyRecovered(int point) {
        var recovered = log();
        // At the last force the rename is visible to this OS. A machine
        // power loss may instead retain the entire previous generation.
        int last = point == 4 ? END + 32 : END;
        assertEquals(last, recovered.lastIndex());
        assertEquals(point == 4 ? last : END - 1, recovered.commitIndex());
        assertEquals(entries(1, last), recovered.entries(1, last));
        recovered.append(entries(last + 1, last + 2));
        assertEquals(last + 2, log().lastIndex());
    }

    private static FileLogStorage full(Path path, Fault io) {
        var log = new FileLogStorage(path, NODE, GROUP, CAPACITY, LogIoObserver.DISABLED, io);
        log.replaceSuffix(0, entries(1, END), END - 1);
        return log;
    }

    /**
     * Process-only crash point. The parent never calls this entry point.
     */
    public static final class Crash {
        public static void main(String[] args) {
            var io = new Fault();
            var log = full(Path.of(args[0]), io);
            io.arm(-Integer.parseInt(args[1]));
            log.replaceSuffix(END, entries(END + 1, END + 32), END + 32);
        }
    }

    private static final class Fault implements DurableFileIo {
        private int mode;
        private int seen;

        void arm(int point) {
            mode = point;
            seen = 0;
        }

        @Override
        public void write(FileChannel channel, ByteBuffer bytes) throws IOException {
            SYSTEM.write(channel, bytes);
        }

        @Override
        public void force(FileChannel channel, boolean metadata) throws IOException {
            if (++seen == Math.abs(mode)) {
                if (mode < 0) {
                    Runtime.getRuntime().halt(81);
                }
                throw new IOException("injected rollover failure");
            }
            SYSTEM.force(channel, metadata);
        }
    }
}

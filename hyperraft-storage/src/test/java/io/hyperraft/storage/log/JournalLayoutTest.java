package io.hyperraft.storage.log;

import static io.hyperraft.storage.log.LogIoObserver.ForceTarget.DATA;
import static io.hyperraft.storage.log.LogIoObserver.ForceTarget.METADATA;
import static org.junit.jupiter.api.Assertions.*;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.core.log.LogEntryKind;
import io.hyperraft.storage.file.DurableFileIo;
import io.hyperraft.storage.file.ReplicaStorageDirectory;
import io.hyperraft.storage.file.StorageIoFailure;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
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
 * Exercises publication through the real storage port, including generation changes.
 */
@ResourceLock(Resources.SYSTEM_PROPERTIES)
final class JournalLayoutTest {
    private static final NodeId NODE = new NodeId("n1");
    private static final GroupId GROUP = new GroupId("g1");
    private final List<LogIoObserver.ForceTarget> forces = new ArrayList<>();
    private String previous;

    @TempDir
    Path root;

    @BeforeEach
    void enable() {
        previous = System.setProperty(LogOpening.JOURNAL_OPTION, "true");
    }

    @AfterEach
    void restore() {
        if (previous == null) {
            System.clearProperty(LogOpening.JOURNAL_OPTION);
        } else {
            System.setProperty(LogOpening.JOURNAL_OPTION, previous);
        }
    }

    @Test
    void ordinaryBatchesAndIsolatedCommitEachForceExactlyOnce() {
        var log = open();
        log.append(new LogEntry(1, 1, LogEntryKind.NO_OP, new byte[0]));
        forces.clear();
        log.appendAtPublication(batch(2, 33), () -> {
            assertTrue(forces.isEmpty());
            assertEquals(1, log.lastIndex());
            return 1;
        });
        assertEquals(List.of(DATA), forces);
        assertEquals(1, log.commitIndex());
        log.replaceSuffix(33, batch(34, 65), 51);
        assertEquals(List.of(DATA, DATA), forces);
        assertEquals(51, log.commitIndex());
        log.commit(65);
        log.commit(65);
        assertEquals(List.of(DATA, DATA, METADATA), forces);
        var recovered = open();
        assertEquals(65, recovered.commitIndex());
        assertEquals(LogEntryKind.NO_OP, recovered.entry(1).orElseThrow().kind());
        assertEquals(batch(2, 65), recovered.entries(2, 65));
    }

    @Test
    void callerChangesCannotDivergeFromThePersistedBatch() {
        var log = open();
        var mutable = new ArrayList<>(batch(1, 4));
        log.appendAtPublication(mutable, () -> {
            mutable.set(2, new LogEntry(3, 1, new byte[] {99}));
            return 0;
        });
        assertEquals(batch(1, 4), log.entries(1, 4));
        assertEquals(batch(1, 4), open().entries(1, 4));
    }

    @Test
    void publishedTermsSurviveTheTransitionUntilDestructiveCleanup() {
        var opening = LogOpening.open(ReplicaStorageDirectory.at(root, NODE, GROUP),
                65536, LogIoObserver.DISABLED, DurableFileIo.SYSTEM);
        var layout = opening.layout();
        layout.append(batch(1, 8), new DurableLogMetadata(0, 0, 8, 3));
        layout.checkpoint();
        layout.fence(new DurableLogMetadata(0, 0, 4, 3));
        // A reader that observed the previous bounds can still require entry 8.
        assertEquals(1, layout.term(8));
        assertEquals(4, open().lastIndex());
    }

    @Test
    void originalAfterForceContractAndPriorPrefixLimitStillHold() {
        var log = open();
        log.append(batch(1, 4));
        forces.clear();
        log.appendWithCommit(batch(5, 6), () -> {
            assertEquals(DATA, forces.getLast());
            assertEquals(4, log.lastIndex());
            return 4;
        });
        assertEquals(4, open().commitIndex());
        assertThrows(IllegalArgumentException.class,
                () -> log.appendAtPublication(batch(7, 8), () -> 7));
        assertThrows(IllegalStateException.class, () -> log.commit(6));
        assertEquals(6, open().lastIndex());
    }

    @Test
    void checkpointPreservesColdAndActiveRecordsAcrossRotations() {
        var log = open();
        int end = JournalWatermark.MAX_ENTRIES;
        log.replaceSuffix(0, batch(1, end), end);
        assertEquals(0, log.segmentStatistics().count());
        log.appendAtPublication(batch(end + 1, end + 3), () -> end);
        assertTrue(log.segmentStatistics().count() > 1);
        var recovered = open();
        assertEquals(end, recovered.commitIndex());
        assertEquals(batch(end - 4, end + 3), recovered.entries(end - 4, end + 3));
        assertEquals(1, recovered.term(end));
        assertEquals(1, recovered.term(end + 1));
        assertEquals(batch(1, 3), recovered.entries(1, 3));
        assertEquals(0, recovered.term(end + 4));
    }

    @Test
    void memoryReadersKeepThePublishedPrefixDuringRollover() throws Exception {
        int end = JournalWatermark.MAX_ENTRIES;
        var entered = new CountDownLatch(1);
        var resume = new CountDownLatch(1);
        var log = new FileLogStorage(root, NODE, GROUP, FileLogStorage.DEFAULT_SEGMENT_BYTES,
                new LogIoObserver() {
                    @Override
                    public void created() {
                        entered.countDown();
                        try {
                            assertTrue(resume.await(10, TimeUnit.SECONDS));
                        } catch (InterruptedException interrupted) {
                            Thread.currentThread().interrupt();
                            throw new AssertionError(interrupted);
                        }
                    }
                });
        log.replaceSuffix(0, batch(1, end), end);
        try (var workers = Executors.newFixedThreadPool(2)) {
            var append = workers.submit(() -> log.append(batch(end + 1, end + 2)));
            try {
                assertTrue(entered.await(5, TimeUnit.SECONDS));
                workers.submit(() -> {
                    assertEquals(1, log.term(1));
                    assertEquals(1, log.term(end));
                    assertEquals(0, log.term(end + 1));
                    assertEquals(end, log.commitIndex());
                    var recent = log.tryReadReplicationBatch(end, 32, 49152).orElseThrow();
                    assertEquals(batch(end, end), recent.entries());
                }).get(2, TimeUnit.SECONDS);
            } finally {
                resume.countDown();
            }
            append.get(5, TimeUnit.SECONDS);
        }
        assertEquals(1, log.term(end + 1));
        assertEquals(end + 2, open().lastIndex());
    }

    @Test
    void byteOverflowFallsBackToSegmentsAndRetainsTheWholeBatch() {
        var log = open();
        log.append(batch(1, 2));
        var large = LongStream.rangeClosed(3, 34)
                .mapToObj(i -> new LogEntry(i, 2, new byte[LogRecordCodec.MAX_ENTRY_BYTES])).toList();
        log.replaceSuffix(2, large, 34);
        log.append(new LogEntry(35, 3, new byte[] {5}));
        var recovered = open();
        assertEquals(large, recovered.entries(3, 34));
        assertEquals(34, recovered.commitIndex());
        assertEquals(3, recovered.term(35));
    }

    @Test
    void conflictsCompactionAndSnapshotReplacementSurviveRestart() {
        var log = open();
        log.replaceSuffix(0, batch(1, 12), 7);
        assertThrows(IllegalArgumentException.class, () -> log.truncateSuffix(6));
        log.replaceSuffix(8, List.of(new LogEntry(9, 2, new byte[] {7})), 8);
        var repaired = open();
        assertEquals(9, repaired.lastIndex());
        assertEquals(2, repaired.term(9));
        assertEquals(0, repaired.term(10));
        repaired.compactPrefix(6, 1);
        repaired.installSnapshot(8, 1);
        var matched = open();
        assertEquals(8, matched.boundaryIndex());
        assertEquals(2, matched.term(9));
        assertThrows(IllegalStateException.class, () -> matched.installSnapshot(8, 3));
        matched.installSnapshot(9, 3);
        matched.append(new LogEntry(10, 4, new byte[] {8}));
        var next = open();
        assertEquals(9, next.commitIndex());
        assertEquals(3, next.boundaryTerm());
        assertTrue(next.entry(9).isEmpty());
        assertEquals(4, next.term(10));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void incompleteSegmentOrCheckpointHeaderNeverSupersedesPublishedTail(boolean segment) {
        open().replaceSuffix(0, batch(1, 10), 5);
        int length = segment ? LogRecordCodec.HEADER_BYTES : JournalHeader.BYTES;
        var log = new FileLogStorage(root, NODE, GROUP, 65536, LogIoObserver.DISABLED,
                new ShortWrite(length));
        var original = assertThrows(StorageIoFailure.class, () -> log.truncateSuffix(7));
        assertSame(original, assertThrows(IllegalStateException.class, log::lastTerm).getCause());
        assertSame(original, assertThrows(IllegalStateException.class,
                () -> log.append(batch(11, 12))).getCause());
        var recovered = open();
        assertEquals(5, recovered.commitIndex());
        assertEquals(batch(1, 10), recovered.entries(1, 10));
        recovered.truncateSuffix(7);
        assertEquals(7, open().lastIndex());
    }

    @Test
    void optInDoesNotConvertAnExistingV1Directory() {
        System.clearProperty(LogOpening.JOURNAL_OPTION);
        open().replaceSuffix(0, batch(1, 5), 5);
        System.setProperty(LogOpening.JOURNAL_OPTION, "true");
        var old = open();
        forces.clear();
        old.append(batch(6, 8));
        assertEquals(List.of(DATA, METADATA, LogIoObserver.ForceTarget.DIRECTORY), forces);
        assertFalse(Files.exists(directory().resolve("segments/.journal-v2")));
        System.clearProperty(LogOpening.JOURNAL_OPTION);
        assertEquals(batch(1, 8), open().entries(1, 8));
    }

    @Test
    void rejectsUnmarkedOrDisabledJournalAndMissingMetadata() throws IOException {
        open().replaceSuffix(0, batch(1, 5), 5);
        System.clearProperty(LogOpening.JOURNAL_OPTION);
        assertThrows(IllegalStateException.class, this::open);
        System.setProperty(LogOpening.JOURNAL_OPTION, "true");
        Path guard = directory().resolve("segments/.journal-v2");
        byte[] contents = Files.readAllBytes(guard);
        Files.delete(guard);
        assertThrows(IllegalStateException.class, this::open);
        Files.write(guard, contents);
        assertEquals(5, open().commitIndex());
        Files.delete(directory().resolve("log.meta"));
        assertThrows(IllegalStateException.class, this::open);
        System.clearProperty(LogOpening.JOURNAL_OPTION);
        assertThrows(IllegalStateException.class, this::open);
    }

    @Test
    void refusesToInitializeAnIncompleteReplica() throws IOException {
        Files.createDirectories(directory());
        Files.write(directory().resolve("election.metadata"), new byte[] {5});
        assertThrows(IllegalStateException.class, this::open);
        assertFalse(Files.exists(directory().resolve("log.meta")));
    }

    private Path directory() {
        return ReplicaStorageDirectory.at(root, NODE, GROUP).path();
    }

    private FileLogStorage open() {
        return new FileLogStorage(root, NODE, GROUP, 65536, new LogIoObserver() {
            @Override
            public void forced(ForceTarget target, long durationNanos) {
                forces.add(target);
            }
        });
    }

    private static List<LogEntry> batch(int start, int end) {
        return LongStream.rangeClosed(start, end)
                .mapToObj(i -> new LogEntry(i, 1, new byte[] {(byte) i})).toList();
    }

    private record ShortWrite(int length) implements DurableFileIo {
        @Override
        public void write(FileChannel channel, ByteBuffer bytes) throws IOException {
            if (bytes.remaining() == length) {
                bytes.limit(length / 2);
            }
            SYSTEM.write(channel, bytes);
        }

        @Override
        public void force(FileChannel channel, boolean metadata) throws IOException {
            SYSTEM.force(channel, metadata);
        }
    }
}

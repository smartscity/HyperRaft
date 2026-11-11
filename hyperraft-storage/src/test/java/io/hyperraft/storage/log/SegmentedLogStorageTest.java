package io.hyperraft.storage.log;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.storage.file.AtomicStorageFile;
import io.hyperraft.storage.file.ReplicaStorageDirectory;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Structural and crash-boundary checks without timing or throughput assertions. */
class SegmentedLogStorageTest {
    private static final NodeId NODE = new NodeId("node");
    private static final GroupId GROUP = new GroupId("group");
    private static final int SEGMENT_BYTES = 64 * 1024;

    @Test
    void followerAppendPublishesLastAndCommitTogetherAfterRecordForce(@TempDir Path root) {
        java.util.concurrent.atomic.AtomicInteger forces = new java.util.concurrent.atomic.AtomicInteger();
        List<Long> writes = new ArrayList<>();
        var log = new FileLogStorage(root, NODE, GROUP, SEGMENT_BYTES, new LogIoObserver() {
            @Override
            public void forced(long durationNanos) {
                forces.incrementAndGet();
            }

            @Override
            public void wrote(long bytes) {
                writes.add(bytes);
            }
        });
        log.append(new LogEntry(1, 1, new byte[] {1}));
        forces.set(0);
        writes.clear();
        log.replaceSuffix(1, List.of(new LogEntry(2, 2, new byte[] {2})), 2);
        assertEquals(List.of(34L, (long) LogMetadataJournalCodec.RECORD_BYTES), writes);
        assertEquals(2, forces.get(), "record force followed by metadata journal force");
        FileLogStorage recovered = log(root);
        assertEquals(2, recovered.lastIndex());
        assertEquals(2, recovered.commitIndex());
        assertEquals(2, recovered.entry(2).orElseThrow().term());
    }

    @Test
    void physicalIoObserverReportsRealForcesAndCannotChangeDurability(@TempDir Path root) {
        class RecordingObserver implements LogIoObserver {
            long forces;
            long bytes;
            long rotations;
            long truncated;

            @Override
            public void forced(long durationNanos) {
                assertTrue(durationNanos >= 0);
                forces++;
            }

            @Override
            public void wrote(long written) {
                bytes += written;
            }

            @Override
            public void rotated() {
                rotations++;
            }

            @Override
            public void truncated(long removed) {
                truncated += removed;
            }
        }
        RecordingObserver observer = new RecordingObserver();
        FileLogStorage log = new FileLogStorage(root, NODE, GROUP, SEGMENT_BYTES, observer);
        log.append(entries(1, 150, 1));
        assertTrue(observer.forces >= 4);
        assertTrue(observer.bytes > 150 * 1024L);
        assertTrue(observer.rotations > 0);
        log.truncateSuffix(100);
        assertTrue(observer.truncated > 0);

        LogIoObserver failingObserver = new LogIoObserver() {
            @Override
            public void forced(long durationNanos) {
                throw new IllegalStateException("observer failure");
            }

            @Override
            public void wrote(long bytes) {
                throw new IllegalStateException("observer failure");
            }
        };
        FileLogStorage reopened = new FileLogStorage(root, NODE, GROUP,
                SEGMENT_BYTES, failingObserver);
        reopened.append(new LogEntry(101, 2, new byte[] {1}));
        reopened.commit(101);
        assertEquals(101, log(root).commitIndex());
    }

    @Test
    void appendAndBatchRotateWithoutRewritingHistoricalSegment(@TempDir Path root)
            throws Exception {
        FileLogStorage log = log(root);
        log.append(entries(1, 150, 1));
        List<Path> before = files(root, GROUP);
        assertTrue(before.size() >= 2);
        byte[] first = Files.readAllBytes(before.getFirst());
        log.append(entries(151, 32, 2));
        assertArrayEquals(first, Files.readAllBytes(before.getFirst()));
        FileLogStorage reopened = log(root);
        assertEquals(182, reopened.lastIndex());
        assertEquals(0, reopened.commitIndex());
        assertEquals(1, reopened.entry(1).orElseThrow().term());
        assertEquals(2, reopened.entry(182).orElseThrow().term());
        assertEquals(26, reopened.entries(50, 75).size());
        assertEquals(32, reopened.entries(151, 182).size());
    }

    @Test
    void onlyUnpublishedTailIsTrimmedOnRestart(@TempDir Path root) throws Exception {
        FileLogStorage log = log(root);
        log.append(entries(1, 3, 1));
        Path active = files(root, GROUP).getLast();
        long durableLength = Files.size(active);
        Files.write(active, new byte[] {0x48, 0x52, 0x52}, StandardOpenOption.APPEND);
        FileLogStorage recovered = log(root);
        assertEquals(3, recovered.lastIndex());
        assertEquals(durableLength, Files.size(active));
        assertEquals(3, recovered.entry(3).orElseThrow().index());
    }

    @Test
    void completeUnpublishedRecordAndTemporaryMetadataHaveNoAuthority(@TempDir Path root)
            throws Exception {
        FileLogStorage log = log(root);
        log.append(new LogEntry(1, 1, new byte[] {1}));
        Path active = files(root, GROUP).getFirst();
        long acceptedLength = Files.size(active);
        var encoded = new LogRecordCodec().encode(new LogEntry(2, 1, new byte[] {2}));
        Files.write(active, encoded.array(), StandardOpenOption.APPEND);
        Path temporary = directory(root, GROUP).resolve("log.meta.tmp");
        Files.write(temporary, new byte[] {1, 2, 3});

        FileLogStorage recovered = log(root);
        assertEquals(1, recovered.lastIndex());
        assertEquals(0, recovered.commitIndex());
        assertFalse(recovered.entry(2).isPresent());
        assertEquals(acceptedLength, Files.size(active));
        recovered.commit(1);
        assertEquals(1, log(root).commitIndex());
    }

    @Test
    void durableRecordCorruptionAndMissingSegmentFailClosed(@TempDir Path root)
            throws Exception {
        FileLogStorage log = log(root);
        log.append(entries(1, 150, 1));
        Path first = files(root, GROUP).getFirst();
        byte[] raw = Files.readAllBytes(first);
        raw[LogRecordCodec.HEADER_BYTES + LogRecordCodec.RECORD_HEADER_BYTES] ^= 1;
        Files.write(first, raw);
        assertTrue(assertThrows(IllegalStateException.class, () -> log(root))
                .getMessage().contains("CORRUPT_LOG"));

        Path separate = root.resolve("missing");
        log(separate).append(entries(1, 150, 1));
        Files.delete(files(separate, GROUP).getFirst());
        assertThrows(IllegalStateException.class, () -> log(separate));
    }

    @Test
    void metadataChecksumAndBoundsFailClosed(@TempDir Path root) throws Exception {
        log(root).append(entries(1, 2, 1));
        Path path = directory(root, GROUP).resolve("log.meta");
        byte[] raw = Files.readAllBytes(path);
        raw[16] ^= 1;
        Files.write(path, raw);
        assertThrows(IllegalStateException.class, () -> log(root));

        Path other = root.resolve("bounds");
        log(other).append(entries(1, 2, 1));
        DurableLogMetadata bad = new DurableLogMetadata(0, 0, 2, 0);
        bad.save(new AtomicStorageFile(directory(other, GROUP).resolve("log.meta")));
        byte[] valid = Files.readAllBytes(directory(other, GROUP).resolve("log.meta"));
        java.nio.ByteBuffer.wrap(valid).putLong(32, 3);
        java.util.zip.CRC32C crc = new java.util.zip.CRC32C();
        crc.update(valid, 0, valid.length - 4);
        java.nio.ByteBuffer.wrap(valid).putInt(valid.length - 4, (int) crc.getValue());
        Files.write(directory(other, GROUP).resolve("log.meta"), valid);
        assertThrows(IllegalStateException.class, () -> log(other));
    }

    @Test
    void invalidRecordLengthAndTruncatedPublishedPayloadFailClosed(@TempDir Path root)
            throws Exception {
        Path badLength = root.resolve("length");
        log(badLength).append(new LogEntry(1, 1, new byte[] {1}));
        Path segment = files(badLength, GROUP).getFirst();
        byte[] raw = Files.readAllBytes(segment);
        java.nio.ByteBuffer.wrap(raw).putInt(LogRecordCodec.HEADER_BYTES + 25,
                LogRecordCodec.MAX_ENTRY_BYTES + 1);
        Files.write(segment, raw);
        assertThrows(IllegalStateException.class, () -> log(badLength));

        Path partialPayload = root.resolve("partial");
        log(partialPayload).append(new LogEntry(1, 1, new byte[] {1, 2, 3}));
        Path truncated = files(partialPayload, GROUP).getFirst();
        byte[] complete = Files.readAllBytes(truncated);
        Files.write(truncated, java.util.Arrays.copyOf(complete, complete.length - 2));
        assertThrows(IllegalStateException.class, () -> log(partialPayload));
    }

    @Test
    void overlappingSegmentAndUnsupportedHeaderFailClosed(@TempDir Path root)
            throws Exception {
        Path overlap = root.resolve("overlap");
        log(overlap).append(entries(1, 150, 1));
        Path injected = directory(overlap, GROUP).resolve("segments")
                .resolve("00000000000000000050.log");
        LogSegment duplicate = LogSegment.create(injected, 50, new LogRecordCodec());
        duplicate.append(entries(50, 2, 1), new LogRecordCodec());
        assertThrows(IllegalStateException.class, () -> log(overlap));

        Path version = root.resolve("version");
        log(version).append(new LogEntry(1, 1, new byte[] {1}));
        Path first = files(version, GROUP).getFirst();
        byte[] raw = Files.readAllBytes(first);
        java.nio.ByteBuffer.wrap(raw).putInt(4, 2);
        Files.write(first, raw);
        assertThrows(IllegalStateException.class, () -> log(version));
    }

    @Test
    void suffixPublicationBeforeCleanupRecoversAndCanAppend(@TempDir Path root)
            throws Exception {
        FileLogStorage log = log(root);
        log.append(entries(1, 150, 1));
        new DurableLogMetadata(0, 0, 50, 0).save(
                new AtomicStorageFile(directory(root, GROUP).resolve("log.meta")));
        FileLogStorage recovered = log(root);
        assertEquals(50, recovered.lastIndex());
        assertFalse(recovered.entry(51).isPresent());
        recovered.append(new LogEntry(51, 2, new byte[] {1}));
        assertEquals(2, log(root).term(51));
    }

    @Test
    void prefixPublicationBeforeCleanupDeletesObsoleteSegments(@TempDir Path root)
            throws Exception {
        FileLogStorage log = log(root);
        log.append(entries(1, 150, 1));
        log.commit(150);
        int allFiles = files(root, GROUP).size();
        new DurableLogMetadata(100, 1, 150, 150).save(
                new AtomicStorageFile(directory(root, GROUP).resolve("log.meta")));
        FileLogStorage recovered = log(root);
        assertEquals(100, recovered.boundaryIndex());
        assertEquals(1, recovered.term(100));
        assertEquals(101, recovered.firstRetainedIndex());
        assertEquals(150, recovered.lastIndex());
        assertTrue(files(root, GROUP).size() < allFiles);
    }

    @Test
    void segmentCreationBeforeMetadataPublicationIsDiscarded(@TempDir Path root)
            throws Exception {
        FileLogStorage log = log(root);
        log.append(new LogEntry(1, 1, new byte[] {1}));
        Path orphan = directory(root, GROUP).resolve("segments")
                .resolve("00000000000000000002.log");
        LogSegment.create(orphan, 2, new LogRecordCodec());
        FileLogStorage reopened = log(root);
        assertEquals(1, reopened.lastIndex());
        assertFalse(Files.exists(orphan));
    }

    @Test
    void suffixTruncationLeavesEarlierSegmentBytesUntouched(@TempDir Path root)
            throws Exception {
        FileLogStorage log = log(root);
        log.append(entries(1, 150, 1));
        Path first = files(root, GROUP).getFirst();
        byte[] historical = Files.readAllBytes(first);
        log.truncateSuffix(100);
        log.append(entries(101, 5, 2));
        assertArrayEquals(historical, Files.readAllBytes(first));
        FileLogStorage reopened = log(root);
        assertEquals(105, reopened.lastIndex());
        assertEquals(2, reopened.term(105));
    }

    @Test
    void healthyRestartDoesNotRewriteSegmentBytes(@TempDir Path root)
            throws Exception {
        FileLogStorage log = log(root);
        log.append(entries(1, 150, 1));
        List<Path> paths = files(root, GROUP);
        List<byte[]> originals = new ArrayList<>();
        for (Path path : paths) {
            originals.add(Files.readAllBytes(path));
        }
        FileLogStorage reopened = log(root);
        assertEquals(150, reopened.lastIndex());
        for (int index = 0; index < paths.size(); index++) {
            assertArrayEquals(originals.get(index), Files.readAllBytes(paths.get(index)));
        }
    }

    @Test
    void corruptedObsoletePrefixCanBeDeletedAfterBoundaryPublication(@TempDir Path root)
            throws Exception {
        FileLogStorage log = log(root);
        log.append(entries(1, 150, 1));
        log.commit(150);
        Path obsolete = files(root, GROUP).getFirst();
        new DurableLogMetadata(100, 1, 150, 150).save(
                new AtomicStorageFile(directory(root, GROUP).resolve("log.meta")));
        Files.write(obsolete, new byte[] {1, 2, 3});
        FileLogStorage recovered = log(root);
        assertFalse(Files.exists(obsolete));
        assertEquals(150, recovered.lastIndex());
        assertEquals(1, recovered.term(101));
    }

    @Test
    void segmentSizeCanChangeOnRestart(@TempDir Path root) {
        FileLogStorage log = new FileLogStorage(root, NODE, GROUP, 128 * 1024);
        log.append(entries(1, 100, 1));
        FileLogStorage reopened = new FileLogStorage(root, NODE, GROUP, SEGMENT_BYTES);
        reopened.append(entries(101, 20, 2));
        assertEquals(120, log(root).lastIndex());
    }

    @Test
    void oneHundredGroupsHaveIndependentLogs(@TempDir Path root) throws Exception {
        for (int group = 0; group < 100; group++) {
            GroupId id = new GroupId("group-" + group);
            FileLogStorage log = new FileLogStorage(root, NODE, id, SEGMENT_BYTES);
            log.append(entries(1, 70, group + 1));
            log.commit(70);
        }
        for (int group = 0; group < 100; group++) {
            GroupId id = new GroupId("group-" + group);
            FileLogStorage log = new FileLogStorage(root, NODE,
                    id, SEGMENT_BYTES);
            assertEquals(group + 1, log.lastTerm());
            assertEquals(70, log.commitIndex());
            assertTrue(files(root, id).size() >= 2);
        }
    }

    private static FileLogStorage log(Path root) {
        return new FileLogStorage(root, NODE, GROUP, SEGMENT_BYTES);
    }

    private static List<LogEntry> entries(int first, int count, long term) {
        ArrayList<LogEntry> entries = new ArrayList<>();
        for (int index = first; index < first + count; index++) {
            entries.add(new LogEntry(index, term, new byte[1024]));
        }
        return entries;
    }

    private static Path directory(Path root, GroupId group) {
        return ReplicaStorageDirectory.at(root, NODE, group).path();
    }

    private static List<Path> files(Path root, GroupId group) throws Exception {
        try (Stream<Path> paths = Files.list(directory(root, group).resolve("segments"))) {
            return paths.sorted().toList();
        }
    }
}

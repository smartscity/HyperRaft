package io.hyperraft.storage.log;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.core.log.LogEntryKind;
import io.hyperraft.storage.file.DurableFileIo;
import io.hyperraft.storage.file.StorageIoFailure;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Checks the actual segment write adapter calls, v1 bytes and publication boundary.
 */
class SegmentBatchWriteTest {
    private static final NodeId NODE = new NodeId("node");
    private static final GroupId GROUP = new GroupId("group");

    @Test
    void oneWriteForThirtyTwoSmallRecordsBeforeDataForce(@TempDir Path root) {
        var io = new RecordingIo();
        var log = openExistingSegment(root, io);
        List<LogEntry> records = IntStream.rangeClosed(2, 33)
                .mapToObj(index -> new LogEntry(index, 1, new byte[] {(byte) index}))
                .toList();

        log.append(records);

        assertEquals(List.of(32 * 34, 44), io.writeSizes);
        assertEquals(List.of(1, 2, 2), io.writesAtForce);
        var recovered = new FileLogStorage(root, NODE, GROUP);
        assertEquals(1, recovered.commitIndex());
        assertEquals(records, recovered.entries(2, 33));
    }

    @Test
    void exactFullChunkAndShortTailShareOneDataForce(@TempDir Path root) {
        var io = new RecordingIo();
        var log = openExistingSegment(root, io);
        List<LogEntry> records = crossingChunkBoundary();

        log.append(records);

        assertEquals(List.of(65536, 34, 44), io.writeSizes);
        assertEquals(List.of(2, 3, 3), io.writesAtForce);
        var recovered = new FileLogStorage(root, NODE, GROUP);
        assertEquals(records, recovered.entries(2, 4));
    }

    @Test
    void incompleteSecondChunkCannotPublishEvenTheCompleteFirstChunk(@TempDir Path root) {
        var io = new DurableFileIo() {
            private int writes;

            @Override
            public void write(FileChannel channel, ByteBuffer bytes) throws IOException {
                int limit = bytes.limit();
                if (++writes == 2) {
                    bytes.limit(limit - 1);
                }
                SYSTEM.write(channel, bytes);
                bytes.limit(limit);
            }

            @Override
            public void force(FileChannel channel, boolean metadata) throws IOException {
                SYSTEM.force(channel, metadata);
            }
        };
        var log = openExistingSegment(root, io);

        assertThrows(StorageIoFailure.class, () -> log.append(crossingChunkBoundary()));
        assertThrows(IllegalStateException.class, () -> log.commit(2));

        var recovered = new FileLogStorage(root, NODE, GROUP);
        assertEquals(1, recovered.lastIndex());
        assertEquals(1, recovered.commitIndex());
        recovered.append(crossingChunkBoundary());
        assertEquals(crossingChunkBoundary(), recovered.entries(2, 4));
    }

    @Test
    void mixedRecordsMatchVersionOneFixtureIncludingEachChecksum(@TempDir Path root)
            throws IOException {
        var codec = new LogRecordCodec();
        Path path = root.resolve("segment.log");
        var segment = LogSegment.create(path, 1, codec);
        List<LogEntry> records = List.of(
                new LogEntry(1, 1, new byte[] {1, 2, 3}),
                new LogEntry(2, 2, LogEntryKind.NO_OP, new byte[0]),
                new LogEntry(3, 2, LogEntryKind.CONFIGURATION, new byte[] {4, 5}));

        segment.append(records, codec);

        byte[] expected = HexFormat.of().parseHex(
                "48525347000000010000000000000001d438f96a"
                + "485252430000000100000000000000010000000000000001010000000301020318b361da"
                + "48525243000000010000000000000002000000000000000202000000007114394a"
                + "48525243000000010000000000000003000000000000000203000000020405526da712");
        assertArrayEquals(expected, Files.readAllBytes(path));
        assertEquals(records, segment.readRange(1, 3, codec));
    }

    private static FileLogStorage openExistingSegment(Path root, DurableFileIo io) {
        var initial = new FileLogStorage(root, NODE, GROUP);
        initial.append(new LogEntry(1, 1, new byte[] {1}));
        initial.commit(1);
        return new FileLogStorage(root, NODE, GROUP, 128 * 1024, LogIoObserver.DISABLED, io);
    }

    private static List<LogEntry> crossingChunkBoundary() {
        return List.of(new LogEntry(2, 1, new byte[32768]),
                new LogEntry(3, 1, new byte[32768 - 2 * LogRecordCodec.RECORD_OVERHEAD]),
                new LogEntry(4, 1, new byte[] {4}));
    }

    private static final class RecordingIo implements DurableFileIo {
        private final List<Integer> writeSizes = new ArrayList<>();
        private final List<Integer> writesAtForce = new ArrayList<>();

        @Override
        public void write(FileChannel channel, ByteBuffer bytes) throws IOException {
            writeSizes.add(bytes.remaining());
            SYSTEM.write(channel, bytes);
        }

        @Override
        public void force(FileChannel channel, boolean metadata) throws IOException {
            writesAtForce.add(writeSizes.size());
            SYSTEM.force(channel, metadata);
        }
    }
}

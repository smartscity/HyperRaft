package io.hyperraft.storage.log;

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
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class BufferedLogWriteTest {
    private static final NodeId NODE = new NodeId("buffered-node");
    private static final GroupId GROUP = new GroupId("group");

    @Test
    void ordinaryBatchUsesOneDataWriteAndReturnsLeaseBeforeUnchangedForces(@TempDir Path root) {
        seed(root);
        try (var pool = new LogWriteBuffers(1)) {
            var io = new CountingIo(pool, 65536);
            var entries = entries(2, 32, 1000);
            try (var log = new FileLogStorage(root, NODE, GROUP, options(pool), io)) {
                log.append(entries);
                assertEquals(1, io.dataWrites);
                assertEquals(1, io.metadataWrites);
                assertEquals(1, io.dataForces);
                assertEquals(1, io.metadataForces);
                assertEquals(1, log.commitIndex());
                log.commit(33);
                assertEquals(1, io.dataForces);
                assertEquals(2, io.metadataForces);
            }
            assertEquals(0, pool.outstandingAcquisitions());
            try (var restored = new FileLogStorage(root, NODE, GROUP)) {
                assertEquals(entries, restored.entries(2, 33));
                assertEquals(33, restored.commitIndex());
            }
        }
    }

    @Test
    void maximumRecordsChunkWithin64KiBWithoutAddingForces(@TempDir Path root) {
        seed(root);
        try (var pool = new LogWriteBuffers(1)) {
            var io = new CountingIo(pool, 65536);
            var entries = entries(2, 32, 32768);
            try (var log = new FileLogStorage(root, NODE, GROUP, options(pool), io)) {
                log.append(entries);
                log.commit(33);
                assertEquals(32, io.dataWrites, "two maximum records cannot fit a 64 KiB slot");
                assertTrue(io.largestWrite <= LogWriteBuffers.BUFFER_BYTES);
                assertEquals(1, io.dataForces, "chunks must not add durability boundaries");
            }
            try (var restored = new FileLogStorage(root, NODE, GROUP)) {
                assertEquals(entries, restored.entries(2, 33));
            }
        }
    }

    @Test
    void partialWriteProgressIsFullyConsumedBeforeForce(@TempDir Path root) {
        seed(root);
        try (var pool = new LogWriteBuffers(1)) {
            var io = new CountingIo(pool, 257);
            var entries = entries(2, 32, 1000);
            try (var log = new FileLogStorage(root, NODE, GROUP, options(pool), io)) {
                log.append(entries);
                log.commit(33);
                assertTrue(io.dataWrites > 32);
                assertEquals(1, io.dataForces);
            }
            try (var restored = new FileLogStorage(root, NODE, GROUP)) {
                assertEquals(entries, restored.entries(2, 33));
            }
        }
    }

    @Test
    void writeForceAndInvalidProgressFailuresReturnTheLeaseAndPoisonOnlyTheLog(@TempDir Path root) {
        for (String failure : List.of("write", "force", "stalled", "limit")) {
            Path trial = root.resolve(failure);
            seed(trial);
            try (var pool = new LogWriteBuffers(1)) {
                DurableFileIo io = new DurableFileIo() {
                    @Override
                    public void write(FileChannel channel, ByteBuffer bytes) throws IOException {
                        if (failure.equals("write")) {
                            var partial = bytes.slice();
                            partial.limit(3);
                            DurableFileIo.SYSTEM.write(channel, partial);
                            throw new IOException("partial data failure");
                        }
                        if (failure.equals("stalled")) {
                            return;
                        }
                        if (failure.equals("limit")) {
                            bytes.limit(bytes.position() + 1);
                        }
                        DurableFileIo.SYSTEM.write(channel, bytes);
                    }

                    @Override
                    public void force(FileChannel channel, boolean metadata) throws IOException {
                        assertEquals(0, pool.outstandingAcquisitions());
                        if (failure.equals("force") && !metadata) {
                            throw new IOException("data force failure");
                        }
                        DurableFileIo.SYSTEM.force(channel, metadata);
                    }
                };
                try (var log = new FileLogStorage(trial, NODE, GROUP, options(pool), io)) {
                    assertThrows(StorageIoFailure.class, () -> log.append(entries(2, 4, 100)));
                    assertEquals(1, log.lastIndex());
                    assertEquals(1, log.commitIndex());
                    assertThrows(IllegalStateException.class, () -> log.append(new LogEntry(2, 1, new byte[0])));
                    assertEquals(0, pool.outstandingAcquisitions());
                    try (var reusable = pool.acquire()) {
                        assertNotNull(reusable.buffer());
                    }
                }
                try (var restored = new FileLogStorage(trial, NODE, GROUP)) {
                    assertEquals(1, restored.lastIndex());
                    assertEquals(1, restored.commitIndex());
                }
            }
        }
    }

    @Test
    void groupCloseAndFailedConstructionLeaveSharedPoolAvailable(@TempDir Path root) throws Exception {
        seed(root);
        try (var pool = new LogWriteBuffers(4)) {
            var first = new FileLogStorage(root, NODE, GROUP, options(pool));
            var otherGroup = new GroupId("other");
            try (var second = new FileLogStorage(root, NODE, otherGroup, options(pool))) {
                first.close();
                second.append(new LogEntry(1, 1, new byte[] {7}));
                Files.write(ReplicaStorageDirectory.at(root, NODE, GROUP).path().resolve("log.meta"), new byte[60]);
                assertThrows(IllegalStateException.class,
                        () -> new FileLogStorage(root, NODE, GROUP, options(pool)));
                second.append(new LogEntry(2, 1, new byte[] {8}));
                second.commit(2);
                assertEquals(2, second.lastIndex());
                assertEquals(0, pool.outstandingAcquisitions());
            }
            try (var lease = pool.acquire()) {
                assertNotNull(lease.buffer());
            }
        }
    }

    @Test
    void existing32RecordPhysicalBatchLimitStillForcesEachBatch(@TempDir Path root) {
        seed(root);
        try (var pool = new LogWriteBuffers(1)) {
            var io = new CountingIo(pool, 65536);
            try (var log = new FileLogStorage(root, NODE, GROUP, options(pool), io)) {
                log.append(entries(2, 64, 1));
                assertEquals(2, io.dataWrites);
                assertEquals(2, io.dataForces);
                assertEquals(1, io.metadataForces);
            }
        }
    }

    @Test
    void invalidTailBeyondPhysicalBatchAndChunkBoundsDoesNotStartIo(@TempDir Path root) {
        for (String invalid : List.of("index", "payload")) {
            Path trial = root.resolve(invalid);
            seed(trial);
            try (var pool = new LogWriteBuffers(1)) {
                var io = new CountingIo(pool, 65536);
                try (var log = new FileLogStorage(trial, NODE, GROUP, options(pool), io)) {
                    var replacement = new ArrayList<>(entries(2, 33, 32768));
                    replacement.add(new LogEntry(invalid.equals("index") ? 36 : 35, 1,
                            new byte[invalid.equals("payload") ? 32769 : 1]));
                    assertThrows(IllegalArgumentException.class, () -> log.append(replacement));
                    assertThrows(IllegalArgumentException.class, () -> log.replaceSuffix(1, replacement, 1));
                    assertEquals(0, io.dataWrites);
                    assertEquals(0, io.metadataWrites);
                    assertEquals(0, io.dataForces);
                    assertEquals(0, io.metadataForces);
                    assertEquals(0, pool.outstandingAcquisitions());
                    assertEquals(1, log.lastIndex());
                    log.append(new LogEntry(2, 1, new byte[] {2}));
                    log.commit(2);
                    assertEquals(2, log.commitIndex(), "validation must not poison a healthy log");
                }
            }
        }
    }

    @Test
    void metadataScratchIsReusedWithoutChangingPublishedRecords(@TempDir Path root) {
        seed(root);
        var targets = new ArrayList<ByteBuffer>();
        var updates = new ArrayList<LogMetadataJournalCodec.Update>();
        DurableFileIo io = new DurableFileIo() {
            @Override
            public void write(FileChannel channel, ByteBuffer bytes) throws IOException {
                if (bytes.getInt(bytes.position()) == 0x48524d55) {
                    targets.add(bytes);
                    byte[] record = new byte[bytes.remaining()];
                    bytes.duplicate().get(record);
                    updates.add(new LogMetadataJournalCodec().decodeUpdate(record));
                }
                DurableFileIo.SYSTEM.write(channel, bytes);
            }

            @Override
            public void force(FileChannel channel, boolean metadata) throws IOException {
                DurableFileIo.SYSTEM.force(channel, metadata);
            }
        };
        try (var pool = new LogWriteBuffers(1);
                var log = new FileLogStorage(root, NODE, GROUP, options(pool), io)) {
            log.append(new LogEntry(2, 1, new byte[] {2}));
            log.commit(2);
            log.append(new LogEntry(3, 1, new byte[] {3}));
            log.commit(3);
        }
        assertEquals(4, targets.size());
        targets.forEach(target -> assertSame(targets.getFirst(), target));
        assertEquals(List.of(3L, 4L, 5L, 6L),
                updates.stream().map(LogMetadataJournalCodec.Update::sequence).toList());
        assertEquals(List.of(1L, 2L, 2L, 3L),
                updates.stream().map(update -> update.metadata().commitIndex()).toList());
        try (var restored = new FileLogStorage(root, NODE, GROUP)) {
            assertEquals(3, restored.lastIndex());
            assertEquals(3, restored.commitIndex());
        }
    }

    @Test
    void invalidMetadataProgressCannotForceOrPublishTheScratchRecord(@TempDir Path root) {
        for (String failure : List.of("stalled", "limit")) {
            Path trial = root.resolve(failure);
            seed(trial);
            var forces = new ArrayList<Boolean>();
            DurableFileIo io = new DurableFileIo() {
                @Override
                public void write(FileChannel channel, ByteBuffer bytes) throws IOException {
                    if (bytes.getInt(bytes.position()) == 0x48524d55) {
                        if (failure.equals("stalled")) {
                            return;
                        }
                        bytes.limit(bytes.position() + 26);
                    }
                    DurableFileIo.SYSTEM.write(channel, bytes);
                }

                @Override
                public void force(FileChannel channel, boolean metadata) throws IOException {
                    forces.add(metadata);
                    DurableFileIo.SYSTEM.force(channel, metadata);
                }
            };
            try (var pool = new LogWriteBuffers(1);
                    var log = new FileLogStorage(trial, NODE, GROUP, options(pool), io)) {
                assertThrows(StorageIoFailure.class, () -> log.append(new LogEntry(2, 1, new byte[] {2})));
                assertEquals(List.of(false), forces, "only data force precedes the failed metadata update");
                assertEquals(1, log.lastIndex());
                assertEquals(1, log.commitIndex());
                assertThrows(IllegalStateException.class, () -> log.commit(1));
                assertEquals(0, pool.outstandingAcquisitions());
            }
            try (var restored = new FileLogStorage(trial, NODE, GROUP)) {
                assertEquals(1, restored.lastIndex());
                assertEquals(1, restored.commitIndex());
            }
        }
    }

    private static FileLogStorageOptions options(LogWriteBuffers pool) {
        return new FileLogStorageOptions(FileLogStorage.DEFAULT_SEGMENT_BYTES, LogIoObserver.DISABLED, pool);
    }

    private static void seed(Path root) {
        try (var log = new FileLogStorage(root, NODE, GROUP)) {
            log.append(new LogEntry(1, 1, new byte[] {1}));
            log.commit(1);
        }
    }

    private static List<LogEntry> entries(long first, int count, int payload) {
        var entries = new ArrayList<LogEntry>();
        for (int i = 0; i < count; i++) {
            entries.add(new LogEntry(first + i, 1, new byte[payload]));
        }
        return List.copyOf(entries);
    }

    private static final class CountingIo implements DurableFileIo {
        private final LogWriteBuffers pool;
        private final int maxWrite;
        private final IdentityHashMap<FileChannel, Boolean> dataChannels = new IdentityHashMap<>();
        private int dataWrites;
        private int metadataWrites;
        private int dataForces;
        private int metadataForces;
        private int largestWrite;

        private CountingIo(LogWriteBuffers pool, int maxWrite) {
            this.pool = pool;
            this.maxWrite = maxWrite;
        }

        @Override
        public void write(FileChannel channel, ByteBuffer bytes) throws IOException {
            boolean data = dataChannels.computeIfAbsent(channel,
                    ignored -> bytes.getInt(bytes.position()) == 0x48525243);
            if (data) {
                dataWrites++;
                assertEquals(1, pool.outstandingAcquisitions());
            } else {
                metadataWrites++;
            }
            largestWrite = Math.max(largestWrite, bytes.remaining());
            int count = Math.min(maxWrite, bytes.remaining());
            ByteBuffer part = bytes.slice(bytes.position(), count);
            DurableFileIo.SYSTEM.write(channel, part);
            bytes.position(bytes.position() + count);
        }

        @Override
        public void force(FileChannel channel, boolean metadata) throws IOException {
            assertEquals(0, pool.outstandingAcquisitions(), "synchronous data copies release before force");
            if (metadata) {
                metadataForces++;
            } else {
                dataForces++;
            }
            DurableFileIo.SYSTEM.force(channel, metadata);
        }
    }
}

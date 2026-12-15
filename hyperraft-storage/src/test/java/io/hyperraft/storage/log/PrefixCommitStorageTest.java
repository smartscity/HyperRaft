package io.hyperraft.storage.log;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.storage.file.DurableFileIo;
import io.hyperraft.storage.file.StorageIoFailure;
import io.hyperraft.storage.log.LogIoObserver.ForceTarget;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Checks the exact publication boundary between a qualified old prefix and
 * newly forced, uncommitted records.
 */
class PrefixCommitStorageTest {
    private static final NodeId NODE = new NodeId("leader");
    private static final GroupId GROUP = new GroupId("group");
    private static final List<LogEntry> BATCH = List.of(entry(3), entry(4));

    @Test
    void advanceDuringDataForceSharesOneMetadataPublication(@TempDir Path root) {
        var events = new ArrayList<String>();
        var eligible = new AtomicLong(1);
        PrefixCommitStorage log = open(root, new LogIoObserver() {
            @Override
            public void forced(ForceTarget target, long durationNanos) {
                events.add(target.name());
                if (target == ForceTarget.DATA) {
                    eligible.set(2);
                }
            }
        }, DurableFileIo.SYSTEM);

        log.appendWithCommit(BATCH, () -> {
            events.add("SAMPLE");
            return eligible.get();
        });

        assertEquals(List.of("DATA", "SAMPLE", "METADATA", "DIRECTORY"), events);
        assertEquals(4, log.lastIndex());
        assertEquals(2, log.commitIndex());
        var recovered = new FileLogStorage(root, NODE, GROUP);
        assertEquals(2, recovered.commitIndex());
        assertEquals(BATCH, recovered.entries(3, 4));
    }

    @Test
    void lateAdvanceNeedsAnotherPublication(@TempDir Path root) {
        var eligible = new AtomicLong(1);
        var samples = new AtomicInteger();
        var log = open(root, new LogIoObserver() {
            @Override
            public void forced(ForceTarget target, long durationNanos) {
                if (target == ForceTarget.METADATA) {
                    eligible.set(2);
                }
            }
        }, DurableFileIo.SYSTEM);

        log.appendWithCommit(BATCH, () -> {
            samples.incrementAndGet();
            return eligible.get();
        });

        assertEquals(1, samples.get());
        assertEquals(2, eligible.get());
        assertEquals(1, log.commitIndex());
        var recovered = new FileLogStorage(root, NODE, GROUP);
        assertEquals(4, recovered.lastIndex());
        assertEquals(1, recovered.commitIndex());
        recovered.commit(2);
        assertEquals(2, new FileLogStorage(root, NODE, GROUP).commitIndex());
    }

    @Test
    void invalidBatchFailsBeforeSamplingAndLeavesLogUsable(@TempDir Path root) {
        var log = open(root, LogIoObserver.DISABLED, DurableFileIo.SYSTEM);
        var samples = new AtomicInteger();
        log.append(List.of());
        assertThrows(IllegalArgumentException.class,
                () -> log.appendWithCommit(List.of(), samples::incrementAndGet));
        assertThrows(IllegalArgumentException.class,
                () -> log.appendWithCommit(List.of(entry(4)), samples::incrementAndGet));
        assertThrows(NullPointerException.class, () -> log.appendWithCommit(BATCH, null));
        assertEquals(0, samples.get());
        log.append(BATCH);
        assertEquals(1, log.commitIndex());
        assertEquals(4, log.lastIndex());
    }

    @Test
    void invalidPrefixCannotRewindOrCommitTheNewBatch(@TempDir Path root) {
        for (long invalid : List.of(0L, 3L, Long.MAX_VALUE)) {
            Path trial = root.resolve("invalid-" + invalid);
            var log = open(trial, LogIoObserver.DISABLED, DurableFileIo.SYSTEM);
            assertThrows(IllegalArgumentException.class,
                    () -> log.appendWithCommit(BATCH, () -> invalid));
            assertUnpublished(trial, log);
        }
    }

    @Test
    void supplierFailurePoisonsTheLogWithoutPublishingTheBatch(@TempDir Path root) {
        var log = open(root, LogIoObserver.DISABLED, DurableFileIo.SYSTEM);
        var failure = new IllegalStateException("qualification failed");
        assertSame(failure, assertThrows(IllegalStateException.class,
                () -> log.appendWithCommit(BATCH, () -> {
                    throw failure;
                })));
        assertUnpublished(root, log);
    }

    @Test
    void failedForceNeverPublishesOnlyOneOfTheBounds(@TempDir Path root) {
        for (int target : List.of(1, 2, 3)) {
            Path trial = root.resolve("force-" + target);
            var io = new DurableFileIo() {
                private int forces;

                @Override
                public void write(FileChannel channel, ByteBuffer bytes) throws IOException {
                    SYSTEM.write(channel, bytes);
                }

                @Override
                public void force(FileChannel channel, boolean metadata) throws IOException {
                    if (++forces == target) {
                        throw new IOException("injected force failure");
                    }
                    SYSTEM.force(channel, metadata);
                }
            };
            var log = open(trial, LogIoObserver.DISABLED, io);
            var samples = new AtomicInteger();
            assertThrows(StorageIoFailure.class, () -> log.appendWithCommit(BATCH, () -> {
                samples.incrementAndGet();
                return 2;
            }));
            assertEquals(target == 1 ? 0 : 1, samples.get());
            assertThrows(IllegalStateException.class, () -> log.commit(2));
            // Directory force runs after rename, so reopen can see the full image.
            var recovered = new FileLogStorage(trial, NODE, GROUP);
            assertEquals(target == 3 ? 4 : 2, recovered.lastIndex());
            assertEquals(target == 3 ? 2 : 1, recovered.commitIndex());
            if (target == 3) {
                assertEquals(BATCH, recovered.entries(3, 4));
            }
        }
    }

    private static void assertUnpublished(Path root, FileLogStorage log) {
        assertThrows(IllegalStateException.class, () -> log.append(BATCH));
        assertThrows(IllegalStateException.class, () -> log.entry(3));
        var recovered = new FileLogStorage(root, NODE, GROUP);
        assertEquals(1, recovered.commitIndex());
        assertEquals(2, recovered.lastIndex());
        assertTrue(recovered.entry(3).isEmpty());
        recovered.appendWithCommit(BATCH, () -> 2);
        assertEquals(2, recovered.commitIndex());
    }

    private static FileLogStorage open(Path root, LogIoObserver observer, DurableFileIo io) {
        var log = new FileLogStorage(root, NODE, GROUP);
        log.append(List.of(entry(1), entry(2)));
        log.commit(1);
        return new FileLogStorage(root, NODE, GROUP, FileLogStorage.DEFAULT_SEGMENT_BYTES, observer, io);
    }

    private static LogEntry entry(long index) {
        return new LogEntry(index, 1, new byte[] {(byte) index});
    }
}

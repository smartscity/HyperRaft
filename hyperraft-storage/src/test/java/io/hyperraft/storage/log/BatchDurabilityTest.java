package io.hyperraft.storage.log;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.storage.file.DurableFileIo;
import io.hyperraft.storage.file.StorageIoFailure;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies real batch publication/recovery after partial writes and failed forces.
 */
class BatchDurabilityTest {
    private static final NodeId NODE = new NodeId("node");
    private static final GroupId GROUP = new GroupId("group");

    @Test
    void oneBatchAmortizesPhysicalOperationsAndRecoversEveryIndividualEntry(@TempDir Path root) {
        var counts = new EnumMap<LogIoObserver.ForceTarget, Integer>(LogIoObserver.ForceTarget.class);
        var observer = new LogIoObserver() {
            @Override
            public void forced(ForceTarget target, long duration) {
                counts.merge(target, 1, Integer::sum);
            }
        };
        var log = new FileLogStorage(root, NODE, GROUP, 65536, observer);
        log.append(entry(1));
        log.commit(1);
        counts.clear();
        List<LogEntry> batch = batch();
        log.append(batch);
        assertEquals(1, log.commitIndex());
        assertEquals(1, counts.get(LogIoObserver.ForceTarget.DATA));
        assertEquals(1, counts.get(LogIoObserver.ForceTarget.METADATA));
        assertEquals(0, counts.getOrDefault(LogIoObserver.ForceTarget.DIRECTORY, 0));
        log.commit(9);
        assertEquals(1, counts.get(LogIoObserver.ForceTarget.DATA));
        assertEquals(2, counts.get(LogIoObserver.ForceTarget.METADATA));
        assertEquals(0, counts.getOrDefault(LogIoObserver.ForceTarget.DIRECTORY, 0));
        var reopened = new FileLogStorage(root, NODE, GROUP);
        assertEquals(9, reopened.commitIndex());
        assertEquals(batch, reopened.entries(2, 9));
    }

    @Test
    void partialWriteAndEachFailedForcePoisonWithoutAcceptingPartialBatch(@TempDir Path root) {
        for (int failAt = 0; failAt <= 3; failAt++) {
            Path trial = root.resolve("failure-" + failAt);
            var initial = new FileLogStorage(trial, NODE, GROUP);
            initial.append(entry(1));
            initial.commit(1);
            int target = failAt;
            var io = new DurableFileIo() {
                private int forces;
                private boolean first = true;

                @Override
                public void write(FileChannel channel, ByteBuffer bytes) throws IOException {
                    if (target == 0 && first) {
                        first = false;
                        ByteBuffer half = bytes.slice();
                        half.limit(Math.max(1, half.remaining() / 2));
                        DurableFileIo.SYSTEM.write(channel, half);
                        throw new IOException("injected partial record write");
                    }
                    DurableFileIo.SYSTEM.write(channel, bytes);
                }

                @Override
                public void force(FileChannel channel, boolean metadata) throws IOException {
                    if (++forces == target) {
                        throw new IOException("injected force failure " + target);
                    }
                    DurableFileIo.SYSTEM.force(channel, metadata);
                }
            };
            var log = new FileLogStorage(trial, NODE, GROUP, 65536, LogIoObserver.DISABLED, io);
            assertThrows(StorageIoFailure.class, () -> {
                log.append(batch());
                log.commit(9);
            });
            assertThrows(IllegalStateException.class, () -> log.append(entry(10)));
            var reopened = new FileLogStorage(trial, NODE, GROUP);
            assertEquals(entry(1), reopened.entry(1).orElseThrow());
            assertTrue(reopened.lastIndex() == 1 || reopened.lastIndex() == 9,
                    "metadata cannot accept only part of the append batch");
            assertTrue(reopened.commitIndex() >= 1);
            if (target < 2) {
                assertEquals(1, reopened.lastIndex());
            }
            if (reopened.lastIndex() == 9) {
                assertEquals(batch(), reopened.entries(2, 9));
            }
        }
    }

    private static List<LogEntry> batch() {
        var entries = new ArrayList<LogEntry>();
        for (int i = 2; i <= 9; i++) {
            entries.add(entry(i));
        }
        return List.copyOf(entries);
    }

    private static LogEntry entry(long index) {
        return new LogEntry(index, 1, new byte[] {(byte) index});
    }
}

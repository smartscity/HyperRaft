package io.hyperraft.storage.log;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
 * Checks prepared generation bytes against the ordinary record codec and
 * exercises the storage port across forced, interrupted and recovered writes.
 */
@ResourceLock(Resources.SYSTEM_PROPERTIES)
final class CheckpointImageTest {
    private static final NodeId NODE = new NodeId("n1");
    private static final GroupId GROUP = new GroupId("image");
    private static final int CAPACITY = FileLogStorage.DEFAULT_SEGMENT_BYTES;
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
    void consecutiveGenerationsPreserveExactSegmentBytesAndGroupIsolation() throws IOException {
        var directory = ReplicaStorageDirectory.at(root, NODE, GROUP);
        var layout = LogOpening.open(directory, CAPACITY, LogIoObserver.DISABLED, DurableFileIo.SYSTEM).layout();
        var expected = ByteBuffer.allocate(1024 * 1024);
        var codec = new LogRecordCodec();
        expected.put(codec.header(1));
        var other = new FileLogStorage(root, NODE, new GroupId("other"));
        other.append(new LogEntry(1, 9, new byte[] {11}));
        for (int i = 0; i < 3; i++) {
            int first = i * 6 + 1;
            var entries = batch(first, first + 5);
            layout.append(entries.subList(0, 2), new DurableLogMetadata(0, 0, first + 1, first - 1));
            layout.append(entries.subList(2, 6), new DurableLogMetadata(0, 0, first + 5, first));
            layout.commit(new DurableLogMetadata(0, 0, first + 5, first + 5));
            layout.checkpoint();
            entries.forEach(entry -> codec.encodeInto(entry, expected));
            assertEquals(entries, layout.entries(first, first + 5));
        }
        try (var files = Files.list(directory.path().resolve("segments"))) {
            var logs = files.filter(p -> p.toString().endsWith(".log")).toList();
            assertEquals(1, logs.size());
            assertArrayEquals(java.util.Arrays.copyOf(expected.array(), expected.position()),
                    Files.readAllBytes(logs.getFirst()));
        }
        var reopened = new FileLogStorage(root, NODE, GROUP);
        assertEquals(18, reopened.commitIndex());
        assertEquals(batch(1, 18), reopened.entries(1, 18));
        assertEquals(9, new FileLogStorage(root, NODE, new GroupId("other")).term(1));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void failedPageOrSegmentForceRetainsOldJournal(boolean partial) {
        var fault = new DurableFileIo() {
            @Override
            public void write(FileChannel channel, ByteBuffer bytes) throws IOException {
                if (partial && bytes.remaining() == 65536) {
                    bytes.limit(777);
                }
                SYSTEM.write(channel, bytes);
            }

            @Override
            public void force(FileChannel channel, boolean metadata) throws IOException {
                if (!partial && !metadata) {
                    throw new IOException("injected segment force failure");
                }
                SYSTEM.force(channel, metadata);
            }
        };
        var log = new FileLogStorage(root, NODE, GROUP, CAPACITY, LogIoObserver.DISABLED, fault);
        log.replaceSuffix(0, batch(1, 7), 3);
        assertThrows(StorageIoFailure.class, () -> log.truncateSuffix(4));
        assertThrows(IllegalStateException.class, () -> log.commit(4));
        var reopened = new FileLogStorage(root, NODE, GROUP);
        assertEquals(3, reopened.commitIndex());
        assertEquals(batch(1, 7), reopened.entries(1, 7));
        reopened.append(batch(8, 9));
        reopened.truncateSuffix(5);
        var replacement = new LogEntry(6, 77, new byte[] {7});
        reopened.append(replacement);
        assertEquals(List.of(replacement), new FileLogStorage(root, NODE, GROUP).entries(6, 6));
    }

    @Test
    void termReaderSeesOnlyThePublishedPrefixWhileSegmentForceIsBlocked() throws Exception {
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var blocking = new DurableFileIo() {
            @Override
            public void write(FileChannel channel, ByteBuffer bytes) throws IOException {
                SYSTEM.write(channel, bytes);
            }

            @Override
            public void force(FileChannel channel, boolean metadata) throws IOException {
                if (!metadata) {
                    entered.countDown();
                    try {
                        if (!release.await(5, TimeUnit.SECONDS)) {
                            throw new IOException("force timeout");
                        }
                    } catch (InterruptedException interruption) {
                        Thread.currentThread().interrupt();
                        throw new IOException(interruption);
                    }
                }
                SYSTEM.force(channel, metadata);
            }
        };
        var log = new FileLogStorage(root, NODE, GROUP, CAPACITY, LogIoObserver.DISABLED, blocking);
        log.replaceSuffix(0, batch(1, 8), 2);
        try (var executor = Executors.newSingleThreadExecutor()) {
            var write = executor.submit(() -> log.truncateSuffix(4));
            try {
                assertTrue(entered.await(3, TimeUnit.SECONDS));
                assertEquals(8, log.term(8));
                assertEquals(2, log.commitIndex());
            } finally {
                release.countDown();
            }
            write.get(3, TimeUnit.SECONDS);
        }
        assertEquals(0, log.term(8));
        assertEquals(4, new FileLogStorage(root, NODE, GROUP).lastIndex());
    }

    private static List<LogEntry> batch(int first, int last) {
        return LongStream.rangeClosed(first, last).mapToObj(i -> {
            byte[] bytes = new byte[i % 3 == 0 ? 47 : 32768];
            java.util.Arrays.fill(bytes, (byte) i);
            return new LogEntry(i, i, bytes);
        }).toList();
    }
}

package io.hyperraft.storage.log;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.storage.file.DurableFileIo;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(30)
final class RecentLogStorageConcurrencyTest {
    private static final NodeId NODE = new NodeId("recent-node");
    private static final GroupId GROUP = new GroupId("recent-group");

    @Test
    void replicationViewBypassesBlockedForceAndIncludesOnlyDurablePrefix(@TempDir Path root)
            throws Exception {
        GateIo io = new GateIo();
        FileLogStorage log = open(root, io);
        log.append(List.of(entry(1, 1), entry(2, 1), entry(3, 1)));
        Gate gate = io.arm(false);
        try (var workers = Executors.newFixedThreadPool(2)) {
            var append = workers.submit(() -> log.append(entry(4, 1)));
            try {
                assertTrue(gate.entered.await(5, TimeUnit.SECONDS));
                var view = workers.submit(() -> log.tryReadReplicationBatch(2, 32, 49152)
                        .orElseThrow()).get(2, TimeUnit.SECONDS);
                assertEquals(1, view.previousIndex());
                assertEquals(1, view.previousTerm());
                assertEquals(List.of(entry(2, 1), entry(3, 1)), view.entries());
                assertTrue(log.tryReadReplicationBatch(4, 32, 49152).isEmpty());
                assertFalse(append.isDone());
            } finally {
                gate.release.countDown();
            }
            append.get(5, TimeUnit.SECONDS);
        }
        assertTrue(open(root, DurableFileIo.SYSTEM).tryReadReplicationBatch(2, 32, 49152).isEmpty());
        assertEquals(1, log.tryReadReplicationBatch(2, 32, 1).orElseThrow().entries().size());
        log.replaceSuffix(1, List.of(entry(2, 2)), 0);
        assertEquals(List.of(entry(2, 2)), log.tryReadReplicationBatch(2, 32, 49152)
                .orElseThrow().entries());
        log.installSnapshot(5, 3);
        assertTrue(log.tryReadReplicationBatch(2, 32, 49152).isEmpty());
    }

    @Test
    void destructiveMutationAndPoisonCannotExposeReplicationViews(@TempDir Path root)
            throws Exception {
        GateIo io = new GateIo();
        FileLogStorage log = open(root, io);
        log.append(List.of(entry(1, 1), entry(2, 1)));
        Gate gate = io.arm(true);
        try (var workers = Executors.newSingleThreadExecutor()) {
            var truncate = workers.submit(() -> log.truncateSuffix(1));
            try {
                assertTrue(gate.entered.await(5, TimeUnit.SECONDS));
                assertTrue(log.tryReadReplicationBatch(1, 32, 49152).isEmpty());
            } finally {
                gate.release.countDown();
            }
            assertThrows(ExecutionException.class, () -> truncate.get(5, TimeUnit.SECONDS));
        }
        assertThrows(IllegalStateException.class, () -> log.tryReadReplicationBatch(1, 32, 49152));
    }

    @Test
    void committedCursorRequiresCompleteHotRangeAndRejectsCompactedEntries(@TempDir Path root) {
        FileLogStorage log = open(root, DurableFileIo.SYSTEM);
        log.append(List.of(entry(1, 1), entry(2, 1), entry(3, 1)));
        log.commit(2);
        assertFalse(log.tryReadCommittedBatch(1, 3).hasNext());
        var cached = log.tryReadCommittedBatch(1, 2);
        assertEquals(entry(1, 1), cached.next());
        log.commit(3);
        assertEquals(entry(2, 1), cached.next());
        assertFalse(cached.hasNext());
        var retained = log.tryReadCommittedBatch(1, 3);
        log.compactPrefix(1, 1);
        assertThrows(IllegalStateException.class, retained::next);
        assertFalse(log.tryReadCommittedBatch(1, 3).hasNext());
        var reopened = open(root, DurableFileIo.SYSTEM);
        assertFalse(reopened.tryReadCommittedBatch(2, 3).hasNext());
        reopened.entry(2).orElseThrow();
        assertFalse(reopened.tryReadCommittedBatch(2, 3).hasNext());
        reopened.entry(3).orElseThrow();
        assertEquals(entry(2, 1), reopened.tryReadCommittedBatch(2, 3).next());
    }

    @Test
    void committedReadsBypassBlockedAppendButUncommittedReadsStaySerialized(@TempDir Path root)
            throws Exception {
        GateIo io = new GateIo();
        FileLogStorage log = open(root, io);
        log.append(List.of(entry(1, 1), entry(2, 1), entry(3, 1)));
        log.commit(2);
        Gate gate = io.arm(false);
        try (var workers = Executors.newFixedThreadPool(3)) {
            var append = workers.submit(() -> log.append(entry(4, 1)));
            try {
                assertTrue(gate.entered.await(5, TimeUnit.SECONDS));
                assertEquals(entry(2, 1), workers.submit(() -> log.entry(2).orElseThrow())
                        .get(2, TimeUnit.SECONDS));
                assertEquals(List.of(entry(1, 1), entry(2, 1)),
                        workers.submit(() -> log.entries(1, 2)).get(2, TimeUnit.SECONDS));
                assertEquals(entry(1, 1),
                        workers.submit(() -> log.tryReadCommittedBatch(1, 2).next()).get(2, TimeUnit.SECONDS));
                var uncommitted = workers.submit(() -> log.entry(3).orElseThrow());
                assertThrows(TimeoutException.class, () -> uncommitted.get(100, TimeUnit.MILLISECONDS));
                gate.release.countDown();
                append.get(5, TimeUnit.SECONDS);
                assertEquals(entry(3, 1), uncommitted.get(5, TimeUnit.SECONDS));
            } finally {
                gate.release.countDown();
            }
        }
        FileLogStorage recovered = open(root, DurableFileIo.SYSTEM);
        assertEquals(4, recovered.lastIndex());
        assertEquals(2, recovered.commitIndex());
    }

    @Test
    void committedReadsBypassBlockedCommitWithoutPublishingNewCommitEarly(@TempDir Path root)
            throws Exception {
        GateIo io = new GateIo();
        FileLogStorage log = open(root, io);
        log.append(List.of(entry(1, 1), entry(2, 1)));
        log.commit(1);
        Gate gate = io.arm(false);
        try (var workers = Executors.newFixedThreadPool(2)) {
            var commit = workers.submit(() -> log.commit(2));
            try {
                assertTrue(gate.entered.await(5, TimeUnit.SECONDS));
                assertEquals(1, log.commitIndex());
                assertEquals(entry(1, 1), workers.submit(() -> log.entry(1).orElseThrow())
                        .get(2, TimeUnit.SECONDS));
                assertFalse(commit.isDone());
            } finally {
                gate.release.countDown();
            }
            commit.get(5, TimeUnit.SECONDS);
        }
        assertEquals(2, open(root, DurableFileIo.SYSTEM).commitIndex());
    }

    @Test
    void failedMutationPoisonsCachedReadsAndRecoveryIgnoresDerivedState(@TempDir Path root)
            throws Exception {
        GateIo io = new GateIo();
        FileLogStorage log = open(root, io);
        log.append(entry(1, 1));
        log.commit(1);
        var cursor = log.tryReadCommittedBatch(1, 1);
        Gate gate = io.arm(true);
        try (var workers = Executors.newSingleThreadExecutor()) {
            var append = workers.submit(() -> log.append(entry(2, 1)));
            try {
                assertTrue(gate.entered.await(5, TimeUnit.SECONDS));
            } finally {
                gate.release.countDown();
            }
            assertThrows(ExecutionException.class, () -> append.get(5, TimeUnit.SECONDS));
        }
        assertThrows(IllegalStateException.class, () -> log.entry(1));
        assertThrows(IllegalStateException.class, () -> log.entries(1, 1));
        assertThrows(IllegalStateException.class, cursor::next);
        assertThrows(IllegalStateException.class, () -> log.tryReadCommittedBatch(1, 1));
        FileLogStorage recovered = open(root, DurableFileIo.SYSTEM);
        assertEquals(1, recovered.lastIndex());
        assertEquals(1, recovered.commitIndex());
        assertEquals(entry(1, 1), recovered.entry(1).orElseThrow());
    }

    @Test
    void replacementCompactionAndSnapshotsCannotReturnOldIdentities(@TempDir Path root) {
        FileLogStorage log = open(root, DurableFileIo.SYSTEM);
        log.append(List.of(entry(1, 1), entry(2, 1), entry(3, 1)));
        log.commit(1);
        assertEquals(entry(3, 1), log.entry(3).orElseThrow());
        log.replaceSuffix(1, List.of(entry(2, 2), entry(3, 2)), 3);
        assertEquals(entry(2, 2), log.entry(2).orElseThrow());
        assertEquals(List.of(entry(2, 2), entry(3, 2)), log.entries(2, 3));
        assertThrows(IllegalArgumentException.class, () -> log.truncateSuffix(1));
        log.compactPrefix(1, 1);
        assertTrue(log.entry(1).isEmpty());
        assertThrows(IllegalArgumentException.class, () -> log.entries(1, 2));
        log.installSnapshot(2, 2);
        assertTrue(log.entry(2).isEmpty());
        assertEquals(entry(3, 2), log.entry(3).orElseThrow());
        assertThrows(IllegalStateException.class, () -> log.installSnapshot(3, 9));
        log.installSnapshot(5, 4);
        assertTrue(log.entry(3).isEmpty());
        log.append(entry(6, 4));
        log.commit(6);
        assertEquals(entry(6, 4), log.entry(6).orElseThrow());
        FileLogStorage reopened = open(root, DurableFileIo.SYSTEM);
        assertEquals(5, reopened.boundaryIndex());
        assertEquals(entry(6, 4), reopened.entry(6).orElseThrow());
    }

    @Test
    void evictionFallsBackToDurableStorageAndRangesKeepValidation(@TempDir Path root) {
        FileLogStorage log = open(root, DurableFileIo.SYSTEM);
        List<LogEntry> entries = java.util.stream.LongStream.rangeClosed(1, 300)
                .mapToObj(index -> entry(index, 1)).toList();
        log.append(entries);
        log.commit(300);
        assertEquals(entries.getFirst(), log.entry(1).orElseThrow());
        assertEquals(entries, log.entries(1, 300));
        assertEquals(List.of(), log.entries(301, 300));
        assertThrows(IllegalArgumentException.class, () -> log.entries(0, 1));
        assertThrows(IllegalArgumentException.class, () -> log.entries(2, 0));
        assertThrows(IllegalArgumentException.class, () -> log.entries(300, 301));
        assertTrue(log.entry(301).isEmpty());
    }

    private static LogEntry entry(long index, long term) {
        return new LogEntry(index, term, new byte[] {(byte) index, (byte) term});
    }

    private static FileLogStorage open(Path root, DurableFileIo io) {
        return new FileLogStorage(root, NODE, GROUP, FileLogStorage.DEFAULT_SEGMENT_BYTES,
                LogIoObserver.DISABLED, io);
    }

    private static final class Gate {
        private final CountDownLatch entered = new CountDownLatch(1);
        private final CountDownLatch release = new CountDownLatch(1);
        private final boolean fail;

        private Gate(boolean fail) {
            this.fail = fail;
        }
    }

    private static final class GateIo implements DurableFileIo {
        private final AtomicReference<Gate> next = new AtomicReference<>();

        Gate arm(boolean fail) {
            Gate gate = new Gate(fail);
            assertTrue(next.compareAndSet(null, gate));
            return gate;
        }

        @Override
        public void write(FileChannel channel, ByteBuffer bytes) throws IOException {
            DurableFileIo.SYSTEM.write(channel, bytes);
        }

        @Override
        public void force(FileChannel channel, boolean metadata) throws IOException {
            Gate gate = next.getAndSet(null);
            if (gate != null) {
                gate.entered.countDown();
                try {
                    if (!gate.release.await(10, TimeUnit.SECONDS)) {
                        throw new IOException("test force gate timed out");
                    }
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IOException(interrupted);
                }
                if (gate.fail) {
                    throw new IOException("injected force failure");
                }
            }
            DurableFileIo.SYSTEM.force(channel, metadata);
        }
    }
}

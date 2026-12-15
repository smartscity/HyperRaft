package io.hyperraft.storage.log;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.storage.file.DurableFileIo;
import io.hyperraft.storage.file.ReplicaStorageDirectory;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumSet;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * Kills a journal writer in a separate JVM and reopens its real files.
 *
 * <p>The OS page cache survives process death. A complete descriptor can
 * therefore be visible before force. Recovery must validate and force it
 * before use. These tests make no power-loss or atomic-sector assumption.
 */
@ResourceLock(Resources.SYSTEM_PROPERTIES)
@Timeout(60)
final class JournalCrashTest {
    private static final NodeId NODE = new NodeId("journal-node");
    private static final GroupId GROUP = new GroupId("journal-group");
    private static final List<LogEntry> HISTORY = List.of(
            entry(1, 1), entry(2, 1), entry(3, 2), entry(4, 2));

    enum Boundary {
        FRAME_WRITTEN(2, 1),
        DESCRIPTOR_WRITTEN(4, 2),
        APPEND_FORCED(4, 2),
        COMMIT_FORCED(4, 4),
        CHECKPOINT_TEMP_FORCED(2, 1, 0),
        CHECKPOINT_RENAMED(2, 1, 1),
        CHECKPOINT_DIRECTORY_FORCED(2, 1, 1),
        TRUNCATION_RENAMED(1, 1, 2);

        private final int last;
        private final int committed;
        private final int replacements;

        Boundary(int last, int committed) {
            this(last, committed, -1);
        }

        Boundary(int last, int committed, int replacements) {
            this.last = last;
            this.committed = committed;
            this.replacements = replacements;
        }

        boolean checkpoint() {
            return replacements >= 0;
        }
    }

    @ParameterizedTest
    @EnumSource(Boundary.class)
    void restartRetainsOnlyThePublishedHistory(Boundary boundary, @TempDir Path root) throws Exception {
        var initial = open(root);
        initial.append(HISTORY.subList(0, 2));
        initial.commit(1);
        Path metadata = ReplicaStorageDirectory.at(root, NODE, GROUP).path().resolve("log.meta");
        var original = header(metadata);
        long originalSize = Files.size(metadata);
        killWriter(root, boundary);

        if (boundary.checkpoint()) {
            assertEquals(original.generation() + boundary.replacements, header(metadata).generation());
            assertEquals(boundary == Boundary.CHECKPOINT_TEMP_FORCED,
                    Files.exists(metadata.resolveSibling("log.meta.tmp")));
        } else if (boundary == Boundary.FRAME_WRITTEN) {
            assertTrue(Files.size(metadata) > originalSize, "expected an orphan frame");
        }

        var forces = EnumSet.noneOf(LogIoObserver.ForceTarget.class);
        var recovered = open(root, new LogIoObserver() {
            @Override
            public void forced(ForceTarget target, long nanos) {
                forces.add(target);
            }
        });
        assertTrue(forces.contains(LogIoObserver.ForceTarget.DIRECTORY));
        if (boundary.replacements <= 0) {
            assertTrue(forces.contains(LogIoObserver.ForceTarget.METADATA),
                    "recovery must force the surviving journal before returning");
        }
        assertEquals(boundary.last, recovered.lastIndex());
        assertEquals(boundary.committed, recovered.commitIndex());
        assertEquals(HISTORY.subList(0, boundary.last), recovered.entries(1, boundary.last));
        assertTrue(recovered.entry(boundary.last + 1).isEmpty());
        if (boundary == Boundary.FRAME_WRITTEN) {
            assertEquals(originalSize, Files.size(metadata), "unpublished bytes must be removed");
        }

        var next = entry(boundary.last + 1, 3);
        recovered.append(next);
        recovered.commit(next.index());
        var reopened = open(root);
        assertEquals(next.index(), reopened.commitIndex());
        assertEquals(next.index(), reopened.lastIndex());
        assertEquals(next, reopened.entry(next.index()).orElseThrow());
        assertEquals(HISTORY.subList(0, boundary.last), reopened.entries(1, boundary.last));
    }

    private static LogEntry entry(int index, int term) {
        return new LogEntry(index, term, new byte[] {(byte) index, (byte) term});
    }

    private static JournalHeader header(Path path) throws IOException {
        return JournalHeader.decode(ByteBuffer.wrap(Files.readAllBytes(path)));
    }

    private static FileLogStorage open(Path root) {
        return open(root, LogIoObserver.DISABLED);
    }

    private static FileLogStorage open(Path root, LogIoObserver observer) {
        String previous = System.setProperty(LogOpening.JOURNAL_OPTION, "true");
        try {
            return new FileLogStorage(root, NODE, GROUP, FileLogStorage.DEFAULT_SEGMENT_BYTES, observer);
        } finally {
            if (previous == null) {
                System.clearProperty(LogOpening.JOURNAL_OPTION);
            } else {
                System.setProperty(LogOpening.JOURNAL_OPTION, previous);
            }
        }
    }

    /**
     * Requires a live writer at the selected boundary. A failed startup or
     * premature exit cannot be counted as a successful kill.
     */
    private static void killWriter(Path root, Boundary boundary) throws Exception {
        Path signal = root.resolve("ready");
        Path output = root.resolve("child.log");
        Process child = new ProcessBuilder(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-D" + LogOpening.JOURNAL_OPTION + "=true",
                "-cp", System.getProperty("hyperraft.test.classpath"),
                Writer.class.getName(), root.toString(), boundary.name())
                .redirectErrorStream(true).redirectOutput(output.toFile()).start();
        try {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
            while (child.isAlive() && !Files.exists(signal) && System.nanoTime() < deadline) {
                Thread.sleep(10);
            }
            assertTrue(Files.exists(signal) && child.isAlive(), boundary + " " + Files.readString(output));
            child.destroyForcibly();
            assertTrue(child.waitFor(10, TimeUnit.SECONDS));
            assertNotEquals(0, child.exitValue());
        } finally {
            if (child.isAlive()) {
                child.destroyForcibly();
                assertTrue(child.waitFor(10, TimeUnit.SECONDS));
            }
        }
    }

    /**
     * Arms only after recovery has re-forced the prior generation. A suffix
     * truncation first checkpoints the old tail, then publishes its shorter
     * logical fence before removing any physical segment bytes.
     */
    public static final class Writer {
        public static void main(String[] args) {
            Path root = Path.of(args[0]);
            var boundary = Boundary.valueOf(args[1]);
            var probe = new CrashProbe(root);
            var log = new FileLogStorage(root, NODE, GROUP, FileLogStorage.DEFAULT_SEGMENT_BYTES, probe, probe);
            probe.arm(boundary);
            if (boundary.checkpoint()) {
                log.truncateSuffix(1);
            } else {
                log.appendAtPublication(HISTORY.subList(2, 4), () -> 2);
                log.commit(4);
            }
            throw new AssertionError("writer missed " + boundary);
        }
    }

    /**
     * Physical observations identify completed writes and forces. The real
     * I/O adapter also exposes the instant after rename and before directory
     * force, which has no post-operation observation of its own.
     */
    private static final class CrashProbe implements LogIoObserver, DurableFileIo {
        private final Path root;
        private Boundary armed;
        private int writes;
        private int temporaryForces;
        private boolean awaitingDirectory;

        private CrashProbe(Path root) {
            this.root = root;
        }

        private void arm(Boundary boundary) {
            armed = boundary;
        }

        @Override
        public void wrote(long bytes) {
            if (armed != null && !armed.checkpoint()) {
                if (++writes == 1) {
                    pauseAt(Boundary.FRAME_WRITTEN);
                } else if (writes == 2) {
                    pauseAt(Boundary.DESCRIPTOR_WRITTEN);
                }
            }
        }

        @Override
        public void forced(ForceTarget target, long nanos) {
            if (armed == null) {
                return;
            }
            if (!armed.checkpoint()) {
                if (target == ForceTarget.DATA) {
                    pauseAt(Boundary.APPEND_FORCED);
                } else if (target == ForceTarget.METADATA) {
                    pauseAt(Boundary.COMMIT_FORCED);
                }
            } else if (target == ForceTarget.METADATA) {
                temporaryForces++;
                awaitingDirectory = true;
                pauseAt(Boundary.CHECKPOINT_TEMP_FORCED);
            } else if (target == ForceTarget.DIRECTORY && temporaryForces == 1) {
                pauseAt(Boundary.CHECKPOINT_DIRECTORY_FORCED);
            }
        }

        @Override
        public void write(FileChannel channel, ByteBuffer bytes) throws IOException {
            DurableFileIo.SYSTEM.write(channel, bytes);
        }

        @Override
        public void force(FileChannel channel, boolean metadata) throws IOException {
            if (awaitingDirectory) {
                awaitingDirectory = false;
                pauseAt(temporaryForces == 1 ? Boundary.CHECKPOINT_RENAMED : Boundary.TRUNCATION_RENAMED);
            }
            DurableFileIo.SYSTEM.force(channel, metadata);
        }

        private void pauseAt(Boundary boundary) {
            if (boundary != armed) {
                return;
            }
            try {
                Files.createFile(root.resolve("ready"));
                new CountDownLatch(1).await(40, TimeUnit.SECONDS);
            } catch (IOException | InterruptedException failure) {
                throw new AssertionError(failure);
            }
            throw new AssertionError("parent did not kill the writer");
        }
    }
}

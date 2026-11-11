package io.hyperraft.storage.log;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.storage.file.StorageIoFailure;
import io.hyperraft.storage.file.DurableFileIo;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Kills a separate storage JVM at real force boundaries without shutdown hooks.
 */
@Timeout(120)
final class LogPublicationCrashTest {
    private static final NodeId NODE = new NodeId("crash-node");
    private static final GroupId GROUP = new GroupId("crash-group");

    @Test
    void forcedProcessDeathPreservesPublicationAndCommittedPrefix(@TempDir Path root)
            throws Exception {
        for (int force : List.of(1, 2, 3, 4)) {
            Path trial = root.resolve("force-" + force);
            FileLogStorage log = open(trial);
            log.append(List.of(entry(1, 1), entry(2, 1)));
            log.commit(1);
            log.close();
            Path signal = trial.resolve("ready");
            Path output = trial.resolve("child.log");
            Process child = new ProcessBuilder(
                    Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                    "-cp", System.getProperty("hyperraft.test.classpath"),
                    CrashWriter.class.getName(), trial.toString(), Integer.toString(force))
                    .redirectErrorStream(true).redirectOutput(output.toFile()).start();
            try {
                long deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
                while (!Files.exists(signal) && child.isAlive() && System.nanoTime() < deadline) {
                    Thread.sleep(10);
                }
                assertTrue(Files.exists(signal), () -> "child did not reach force " + force
                        + ": " + readOutput(output));
                assertTrue(child.isAlive());
                child.destroyForcibly();
                assertTrue(child.waitFor(10, TimeUnit.SECONDS));
                assertNotEquals(0, child.exitValue());
                FileLogStorage recovered = open(trial);
                assertEquals(entry(1, 1), recovered.entry(1).orElseThrow());
                if (force < 4) {
                    // The journal lower-bound fence is durable before cleanup.
                    assertEquals(1, recovered.lastIndex());
                    assertEquals(1, recovered.commitIndex());
                    assertTrue(recovered.entry(2).isEmpty());
                } else {
                    assertEquals(2, recovered.lastIndex());
                    assertEquals(2, recovered.commitIndex());
                    assertEquals(entry(2, 2), recovered.entry(2).orElseThrow());
                }
                long next = recovered.lastIndex() + 1;
                recovered.append(entry(next, 3));
                recovered.commit(next);
                assertEquals(next, open(trial).commitIndex());
            } finally {
                if (child.isAlive()) {
                    child.destroyForcibly();
                    assertTrue(child.waitFor(10, TimeUnit.SECONDS));
                }
            }
        }
    }

    @Test
    void processDeathAtEveryBatchPublicationBoundaryNeverAcceptsAPartialBatch(@TempDir Path root)
            throws Exception {
        for (int boundary = 0; boundary <= 3; boundary++) {
            Path trial = root.resolve("batch-" + boundary);
            FileLogStorage log = open(trial);
            log.append(entry(1, 1));
            log.commit(1);
            log.close();
            Path signal = trial.resolve("ready");
            Path output = trial.resolve("child.log");
            Process child = new ProcessBuilder(
                    Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                    "-cp", System.getProperty("hyperraft.test.classpath"),
                    BatchCrashWriter.class.getName(), trial.toString(), Integer.toString(boundary))
                    .redirectErrorStream(true).redirectOutput(output.toFile()).start();
            try {
                long deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
                while (!Files.exists(signal) && child.isAlive() && System.nanoTime() < deadline) {
                    Thread.sleep(10);
                }
                assertTrue(Files.exists(signal), () -> readOutput(output));
                child.destroyForcibly();
                assertTrue(child.waitFor(10, TimeUnit.SECONDS));
                FileLogStorage recovered = open(trial);
                assertEquals(boundary < 2 ? 1 : 9, recovered.lastIndex());
                assertEquals(boundary < 3 ? 1 : 9, recovered.commitIndex());
                for (long index = 1; index <= recovered.lastIndex(); index++) {
                    assertEquals(entry(index, 1), recovered.entry(index).orElseThrow());
                }
            } finally {
                if (child.isAlive()) {
                    child.destroyForcibly();
                    assertTrue(child.waitFor(10, TimeUnit.SECONDS));
                }
            }
        }
    }

    /**
     * Boundary zero is after record writes but before force; 1..3 cover append
     * data force, append journal force, and commit journal force.
     */
    public static final class BatchCrashWriter {
        public static void main(String[] args) {
            Path root = Path.of(args[0]);
            int boundary = Integer.parseInt(args[1]);
            var log = new FileLogStorage(root, NODE, GROUP, FileLogStorage.DEFAULT_SEGMENT_BYTES,
                    new LogIoObserver() {
                        private int forces;

                        @Override
                        public void wrote(long bytes) {
                            if (boundary == 0) {
                                pause();
                            }
                        }

                        @Override
                        public void forced(long nanos) {
                            if (++forces == boundary) {
                                pause();
                            }
                        }

                        private void pause() {
                            try {
                                Files.writeString(root.resolve("ready"), "ready");
                                new CountDownLatch(1).await();
                            } catch (Exception failure) {
                                throw new AssertionError(failure);
                            }
                        }
                    });
            var entries = new java.util.ArrayList<LogEntry>();
            for (int index = 2; index <= 9; index++) {
                entries.add(entry(index, 1));
            }
            log.append(entries);
            log.commit(9);
            throw new AssertionError("batch crash boundary not reached");
        }
    }

    @Test
    void failedMetadataPublicationPoisonsLiveAdapterAndTrimsUnpublishedBytes(@TempDir Path root)
            throws Exception {
        try (FileLogStorage initial = open(root)) {
            initial.append(entry(1, 1));
            initial.commit(1);
        }
        DurableFileIo failingMetadata = new DurableFileIo() {
            @Override
            public void write(FileChannel channel, ByteBuffer bytes) throws IOException {
                if (bytes.remaining() == LogMetadataJournalCodec.RECORD_BYTES) {
                    throw new IOException("injected metadata journal write failure");
                }
                DurableFileIo.SYSTEM.write(channel, bytes);
            }

            @Override
            public void force(FileChannel channel, boolean metadata) throws IOException {
                DurableFileIo.SYSTEM.force(channel, metadata);
            }
        };
        try (FileLogStorage log = new FileLogStorage(root, NODE, GROUP,
                FileLogStorage.DEFAULT_SEGMENT_BYTES, LogIoObserver.DISABLED, failingMetadata)) {
            assertThrows(StorageIoFailure.class,
                    () -> log.replaceSuffix(1, List.of(entry(2, 2)), 2));
            assertThrows(IllegalStateException.class, () -> log.entry(2));
        }
        FileLogStorage recovered = open(root);
        assertEquals(1, recovered.lastIndex());
        assertEquals(1, recovered.commitIndex());
        assertTrue(recovered.entry(2).isEmpty());
        recovered.replaceSuffix(1, List.of(entry(2, 2)), 2);
        assertEquals(2, open(root).commitIndex());
    }

    private static String readOutput(Path path) {
        try {
            return Files.readString(path);
        } catch (java.io.IOException failure) {
            return failure.toString();
        }
    }

    private static FileLogStorage open(Path root) {
        return new FileLogStorage(root, NODE, GROUP);
    }

    private static LogEntry entry(long index, long term) {
        return new LogEntry(index, term, new byte[] {(byte) index, (byte) term});
    }

    /**
     * Uses the existing physical-I/O observer to pause after a completed force.
     */
    public static final class CrashWriter {
        public static void main(String[] args) {
            Path root = Path.of(args[0]);
            int stopAfter = Integer.parseInt(args[1]);
            var log = new FileLogStorage(root, NODE, GROUP, FileLogStorage.DEFAULT_SEGMENT_BYTES,
                    new LogIoObserver() {
                        private int forces;

                        @Override
                        public void forced(long durationNanos) {
                            if (++forces == stopAfter) {
                                try {
                                    Files.writeString(root.resolve("ready"), Integer.toString(forces));
                                    new CountDownLatch(1).await();
                                } catch (Exception failure) {
                                    throw new AssertionError(failure);
                                }
                            }
                        }
                    });
            log.replaceSuffix(1, List.of(entry(2, 2)), 2);
            throw new AssertionError("crash boundary not reached");
        }
    }
}

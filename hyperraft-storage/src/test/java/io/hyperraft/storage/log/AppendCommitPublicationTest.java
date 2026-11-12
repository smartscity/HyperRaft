package io.hyperraft.storage.log;

import static org.junit.jupiter.api.Assertions.*;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.storage.file.DurableFileIo;
import io.hyperraft.storage.file.StorageIoFailure;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/**
 * Qualifies the append-only subset of replaceSuffix using real force and crash boundaries.
 */
@Timeout(90)
class AppendCommitPublicationTest {
    private static final NodeId NODE = new NodeId("append-commit-node");
    private static final GroupId GROUP = new GroupId("append-commit-group");

    @Test
    void appendOnlyPublicationHasOneDataAndOneMetadataForce(@TempDir Path root) {
        seed(root);
        var forces = new ArrayList<LogIoObserver.ForceTarget>();
        var truncated = new ArrayList<Long>();
        try (var log = new FileLogStorage(root, NODE, GROUP, FileLogStorage.DEFAULT_SEGMENT_BYTES,
                new LogIoObserver() {
                    @Override
                    public void forced(ForceTarget target, long durationNanos) {
                        forces.add(target);
                    }

                    @Override
                    public void truncated(long bytes) {
                        truncated.add(bytes);
                    }
                })) {
            forces.clear();
            log.replaceSuffix(3, List.of(entry(4), entry(5)), 3);
            assertEquals(List.of(LogIoObserver.ForceTarget.DATA, LogIoObserver.ForceTarget.METADATA), forces);
            assertTrue(truncated.isEmpty());
            assertEquals(5, log.lastIndex());
            assertEquals(3, log.commitIndex());
        }
        assertRecovered(root, 5, 3);
    }

    @Test
    void dataOrMetadataForceFailurePoisonsLiveStorageWithoutPartialRecovery(@TempDir Path root) {
        for (boolean metadataFailure : List.of(false, true)) {
            Path trial = root.resolve(metadataFailure ? "metadata" : "data");
            seed(trial);
            var io = new FailingForce(metadataFailure);
            try (var log = new FileLogStorage(trial, NODE, GROUP, FileLogStorage.DEFAULT_SEGMENT_BYTES,
                    LogIoObserver.DISABLED, io)) {
                io.armed = true;
                assertThrows(StorageIoFailure.class,
                        () -> log.replaceSuffix(3, List.of(entry(4), entry(5)), 3));
                assertEquals(1, io.failures);
                assertEquals(3, log.lastIndex(), "failed publication never updates the live durable view");
                assertEquals(1, log.commitIndex());
                assertThrows(IllegalStateException.class, () -> log.append(entry(4)));
                assertThrows(IllegalStateException.class, () -> log.entry(1));
            }
            try (var recovered = new FileLogStorage(trial, NODE, GROUP)) {
                long last = recovered.lastIndex();
                assertTrue(last == 3 || (metadataFailure && last == 5),
                        "a complete metadata record after interrupted force has an uncertain outcome");
                assertEquals(last == 3 ? 1 : 3, recovered.commitIndex());
                for (long index = 1; index <= last; index++) {
                    assertEquals(entry(index), recovered.entry(index).orElseThrow());
                }
                assertTrue(recovered.entry(last + 1).isEmpty());
            }
        }
    }

    @Test
    void processDeathNeverRecoversAPartialCombinedPublication(@TempDir Path root) throws Exception {
        for (int boundary = 0; boundary <= 2; boundary++) {
            Path trial = root.resolve("crash-" + boundary);
            seed(trial);
            Path ready = trial.resolve("ready");
            Path output = trial.resolve("child.log");
            Process child = new ProcessBuilder(
                    Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                    "-cp", System.getProperty("hyperraft.test.classpath"),
                    CombinedCrashWriter.class.getName(), trial.toString(), Integer.toString(boundary))
                    .redirectErrorStream(true).redirectOutput(output.toFile()).start();
            try {
                long deadline = System.nanoTime() + Duration.ofSeconds(15).toNanos();
                while (!Files.exists(ready) && child.isAlive() && System.nanoTime() < deadline) {
                    Thread.sleep(10);
                }
                assertTrue(Files.exists(ready), () -> read(output));
                child.destroyForcibly();
                assertTrue(child.waitFor(10, TimeUnit.SECONDS));
                assertNotEquals(0, child.exitValue());
                assertRecovered(trial, boundary < 2 ? 3 : 5, boundary < 2 ? 1 : 3);
            } finally {
                if (child.isAlive()) {
                    child.destroyForcibly();
                    assertTrue(child.waitFor(10, TimeUnit.SECONDS));
                }
            }
        }
    }

    private static void seed(Path root) {
        try (var log = new FileLogStorage(root, NODE, GROUP)) {
            log.append(List.of(entry(1), entry(2), entry(3)));
            log.commit(1);
        }
    }

    private static void assertRecovered(Path root, long last, long committed) {
        try (var log = new FileLogStorage(root, NODE, GROUP)) {
            assertEquals(last, log.lastIndex());
            assertEquals(committed, log.commitIndex());
            for (long index = 1; index <= last; index++) {
                assertEquals(entry(index), log.entry(index).orElseThrow());
            }
            assertTrue(log.entry(last + 1).isEmpty());
        }
    }

    private static LogEntry entry(long index) {
        return new LogEntry(index, 1, new byte[] {(byte) index});
    }

    private static String read(Path file) {
        try {
            return Files.readString(file);
        } catch (IOException error) {
            return error.toString();
        }
    }

    private static final class FailingForce implements DurableFileIo {
        private final boolean metadata;
        private boolean armed;
        private int failures;

        FailingForce(boolean metadata) {
            this.metadata = metadata;
        }

        @Override
        public void write(FileChannel channel, ByteBuffer bytes) throws IOException {
            DurableFileIo.SYSTEM.write(channel, bytes);
        }

        @Override
        public void force(FileChannel channel, boolean actualMetadata) throws IOException {
            if (armed && metadata == actualMetadata) {
                armed = false;
                failures++;
                throw new IOException("injected combined-publication force failure");
            }
            DurableFileIo.SYSTEM.force(channel, actualMetadata);
        }
    }

    /**
     * Pauses after data write, data force or combined metadata force, without close.
     */
    public static final class CombinedCrashWriter {
        public static void main(String[] arguments) {
            Path root = Path.of(arguments[0]);
            int boundary = Integer.parseInt(arguments[1]);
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
                        public void forced(long durationNanos) {
                            if (++forces == boundary) {
                                pause();
                            }
                        }

                        private void pause() {
                            try {
                                Files.writeString(root.resolve("ready"), "ready");
                                new CountDownLatch(1).await();
                            } catch (Exception error) {
                                throw new AssertionError(error);
                            }
                        }
                    });
            log.replaceSuffix(3, List.of(entry(4), entry(5)), 3);
            throw new AssertionError("combined crash boundary not reached");
        }
    }
}

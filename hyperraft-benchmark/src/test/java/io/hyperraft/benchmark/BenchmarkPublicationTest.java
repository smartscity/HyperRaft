package io.hyperraft.benchmark;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.hyperraft.tools.concurrent.BoundedExecutorFactory;
import io.hyperraft.tools.concurrent.ExecutorSpec;
import io.hyperraft.tools.concurrent.ShutdownPolicy;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Verifies lifecycle evidence publication while a launcher observes readiness.
 */
final class BenchmarkPublicationTest {
    @Test
    void concurrentReaderOnlySeesCompletePublishedDocuments(@TempDir Path root) throws Exception {
        // Large documents keep the partial-write window visible to a concurrent reader.
        var value = Map.of("runId", "publication-test", "padding", "x".repeat(1_048_576));
        String expected = BenchmarkReporter.json(value) + "\n";
        var watching = new CountDownLatch(1);
        try (var reader = BoundedExecutorFactory.INSTANCE.create(
                new ExecutorSpec("benchmark-publication-test", 1, 1, ShutdownPolicy.DRAIN))) {
            var observed = reader.executor().submit(() -> {
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
                watching.countDown();
                for (int index = 0; index < 16; index++) {
                    Path ready = root.resolve("ready-" + index + ".json");
                    while (!Files.exists(ready) && System.nanoTime() < deadline) {
                        Thread.yield();
                    }
                    assertTrue(Files.exists(ready), "publication did not complete");
                    assertEquals(expected, Files.readString(ready));
                }
                return null;
            });
            assertTrue(watching.await(2, TimeUnit.SECONDS));
            for (int index = 0; index < 16; index++) {
                BenchmarkReporter.writeAtomically(root.resolve("ready-" + index + ".json"), value);
            }
            observed.get(15, TimeUnit.SECONDS);
        }
        try (var files = Files.list(root)) {
            assertEquals(16, files.count());
        }
    }

    @Test
    void publicationFailureRemovesStagingFileAndPreservesDestination(@TempDir Path root)
            throws Exception {
        Path destination = Files.createDirectory(root.resolve("ready.json"));
        Files.writeString(destination.resolve("owned"), "keep");
        assertThrows(IOException.class, () -> BenchmarkReporter.writeAtomically(
                destination, Map.of("runId", "failed")));
        assertEquals("keep", Files.readString(destination.resolve("owned")));
        try (var files = Files.list(root)) {
            assertEquals(List.of(destination), files.toList());
        }
    }

    @Test
    void serializationFailurePublishesNothingAndRemovesStagingFile(@TempDir Path root) {
        Object invalid = new Object() {
            @Override
            public String toString() {
                throw new IllegalStateException("serialization failed");
            }
        };
        assertThrows(IllegalStateException.class, () -> BenchmarkReporter.writeAtomically(
                root.resolve("ready.json"), invalid));
        assertFalse(Files.exists(root.resolve("ready.json")));
        try (var files = Files.list(root)) {
            assertEquals(0, files.count());
        } catch (IOException failure) {
            throw new AssertionError(failure);
        }
    }
}

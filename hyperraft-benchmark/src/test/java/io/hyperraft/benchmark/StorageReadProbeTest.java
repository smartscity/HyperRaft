package io.hyperraft.benchmark;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import java.nio.file.Files;
import java.nio.file.Path;
import jdk.jfr.consumer.RecordingFile;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Verifies explicit segment-probe coverage for the separate cache-cold fixture.
 */
class StorageReadProbeTest {
    @Test
    void reopenReadsColdOnceThenServesIdenticalWarmEntries(@TempDir Path root) throws Exception {
        assumeTrue(Boolean.getBoolean("benchmark.normalWriteProbes"));
        StorageReadMatrixCase.main(new String[] {Path.of("build/storage-read-fixture").toAbsolutePath().toString(), root.resolve("data").toString()});
        Path recording;
        try (var files = Files.walk(Path.of("build/storage-read-fixture"))) {
            recording = files.filter(path -> path.getFileName().toString().equals("reads.jfr"))
                    .findFirst().orElseThrow();
        }
        long reads = 0;
        long bytes = 0;
        try (var input = new RecordingFile(recording)) {
            while (input.hasMoreEvents()) {
                var event = input.readEvent();
                if (event.getEventType().getName().equals("io.hyperraft.NormalWriteProbe")
                        && event.getString("stage").equals("SEGMENT_READ")) {
                    assertFalse(event.getBoolean("failed"));
                    reads++;
                    bytes += event.getLong("bytes");
                }
            }
        }
        assertEquals(128, reads);
        assertEquals(128 * (29 + 33), bytes);
    }
}

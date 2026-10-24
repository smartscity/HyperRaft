package io.hyperraft.benchmark;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class BenchmarkEvidenceTest {
    @Test
    void rawHistogramRetainsSmallValuesAndEverySample() {
        LatencyHistogram histogram = new LatencyHistogram();
        for (int value = 1; value < 128; value++) {
            histogram.record(value);
        }
        assertEquals(127, histogram.snapshot().stream().mapToLong(
                LatencyHistogram.Bucket::count).sum());
        assertEquals(127, histogram.percentile(100));
        assertEquals(64, histogram.percentile(50));
    }

    @Test
    void fixedScheduleIncludesFractionalLastSlot() {
        assertEquals(8, BenchmarkRunner.scheduledRequests(Duration.ofSeconds(2), 4));
        assertEquals(3, BenchmarkRunner.scheduledRequests(Duration.ofMillis(501), 4));
    }

    @Test
    void invocationRejectsUnsupportedPropertiesAndIteration(@TempDir Path temporary)
            throws Exception {
        Path file = temporary.resolve("case.properties");
        String properties = """
                name=smoke
                nodes=3
                groups=1
                payloadBytes=32
                clients=4
                inflight=8
                mode=CLOSED
                targetTps=0
                hotPercent=0
                stripes=2
                warmupSeconds=10
                measureSeconds=20
                iterations=3
                iteration=2
                """;
        Files.writeString(file, properties);
        assertEquals(2, BenchmarkCase.read(file).iteration());
        Files.writeString(file, properties + "sync=false\n");
        assertThrows(IllegalArgumentException.class, () -> BenchmarkCase.read(file));
        Files.writeString(file, properties.replace("iteration=2", "iteration=4"));
        assertThrows(IllegalArgumentException.class, () -> BenchmarkCase.read(file));
    }

    @Test
    void environmentRecordsActualDataFilesystemAndContract(@TempDir Path temporary) {
        var metadata = BenchmarkEnvironment.capture(temporary);
        assertEquals(temporary.toAbsolutePath().toString(), metadata.get("dataDirectory"));
        assertEquals("same-jvm-loopback-udp", metadata.get("topology"));
        assertEquals("majority-durable-commit-and-leader-apply", metadata.get("consistency"));
        assertTrue(metadata.containsKey("jdkVendor"));
        assertTrue(metadata.containsKey("storageId"));
    }
}

package io.hyperraft.benchmark;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.Files;
import java.nio.file.Path;
import jdk.jfr.consumer.RecordingFile;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * Checks native first-write histories and unambiguous request trace identity.
 */
@Timeout(90)
@EnabledIfSystemProperty(named = "hyperraft.diagnostics", matches = "true")
class NormalSingleWriteTest {
    @ParameterizedTest
    @EnumSource(BenchmarkEngine.class)
    void firstBusinessWriteHasNoWarmup(BenchmarkEngine engine,
            @org.junit.jupiter.api.io.TempDir Path data) throws Exception {
        Path output = Path.of("build/single-write-fixtures", engine.name());
        NormalSingleWriteCase.main(new String[] {engine.name(), output.toString(), data.toString()});
        try (var files = Files.walk(output)) {
            var recording = files.filter(path -> path.getFileName().toString().equals("stages.jfr"))
                    .max(java.util.Comparator.comparing(Path::toString)).orElseThrow();
            var stages = RecordingFile.readAllEvents(recording).stream().filter(event ->
                    event.getEventType().getName().equals("io.hyperraft.AccountStage")).toList();
            var requests = stages.stream().filter(event -> event.getString("stage").equals("REQUEST")).toList();
            assertEquals(1, requests.size());
            assertEquals(1, requests.getFirst().getLong("requestId"));
            var ready = stages.stream().filter(event -> event.getString("stage").equals("SINGLE_READY"))
                    .findFirst().orElseThrow();
            assertTrue(ready.getLong("endNanos") - ready.getLong("startNanos") >= 500_000_000L);
            assertTrue(requests.getFirst().getLong("startNanos") >= ready.getLong("endNanos"));
            assertEquals(3, stages.stream().filter(event -> event.getString("stage").equals("COMPUTE")).count());
            if (Boolean.getBoolean("benchmark.atomicWriteProbes")) {
                var leaves = RecordingFile.readAllEvents(recording).stream().filter(event ->
                        event.getEventType().getName().equals("io.hyperraft.AtomicWriteProbe")).toList();
                assertFalse(leaves.isEmpty());
                assertFalse(leaves.stream().anyMatch(event -> event.getBoolean("failed")));
                var required = engine == BenchmarkEngine.HYPERRAFT
                        ? java.util.List.of("io.hyperraft.runtime.replica.LeaderLogReservations.reserve",
                                "io.hyperraft.storage.file.DurableFileIo$1.force")
                        : java.util.List.of("com.alipay.sofa.jraft.core.NodeImpl.apply", "org.rocksdb.RocksDB.write");
                for (String method : required) {
                    assertTrue(leaves.stream().anyMatch(event -> event.getString("method").equals(method)), method);
                }
                assertTrue(leaves.stream().anyMatch(event -> event.getString("method")
                        .equals("io.hyperraft.benchmark.account.AccountComputation.prepare")));
                assertTrue(leaves.stream().allMatch(event -> event.getLong("endNanos") >= event.getLong("startNanos")));
            }
        }
    }
}

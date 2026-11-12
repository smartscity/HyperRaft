package io.hyperraft.benchmark;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.Files;
import java.nio.file.Path;
import jdk.jfr.consumer.RecordingFile;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Checks native first-write histories and unambiguous request trace identity.
 */
@Timeout(90)
@EnabledIfSystemProperty(named = "hyperraft.diagnostics", matches = "true")
class NormalSingleWriteTest {
    @ParameterizedTest
    @CsvSource({"HYPERRAFT,false", "JRAFT,false", "HYPERRAFT,true", "JRAFT,true"})
    void firstBusinessWriteHasNoWarmup(BenchmarkEngine engine, boolean preload,
            @org.junit.jupiter.api.io.TempDir Path data) throws Exception {
        Path output = Path.of("build/single-write-fixtures", engine.name() + (preload ? "-preload" : ""));
        String previous = System.getProperty("benchmark.classPreload");
        try {
            System.setProperty("benchmark.classPreload", Boolean.toString(preload));
            NormalSingleWriteCase.main(new String[] {engine.name(), output.toString(), data.toString()});
        } finally {
            if (previous == null) {
                System.clearProperty("benchmark.classPreload");
            } else {
                System.setProperty("benchmark.classPreload", previous);
            }
        }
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
            long issued = requests.getFirst().getLong("startNanos");
            assertTrue(stages.stream().filter(event -> event.getString("stage").equals("COMPUTE"))
                    .allMatch(event -> event.getLong("startNanos") >= issued), "no preparation request may run");
            var startupTypes = engine == BenchmarkEngine.HYPERRAFT
                    ? java.util.Set.of("io.hyperraft.runtime.replica.ReplicaInboxWork$Appends",
                            "io.hyperraft.runtime.state.ApplyResultNotification",
                            "io.hyperraft.runtime.state.WriteApplication$State",
                            "io.hyperraft.server.write.WriteCompletionTracker$1",
                            "io.hyperraft.benchmark.account.AccountComputation")
                    : java.util.Set.of("io.hyperraft.benchmark.account.AccountComputation");
            for (var event : RecordingFile.readAllEvents(recording)) {
                if (event.getEventType().getName().equals("jdk.ClassLoad")
                        && startupTypes.contains(event.getClass("loadedClass").getName())) {
                    assertFalse(event.getEndTime().isAfter(ready.getStartTime()),
                            "prepared first-write types must load before readiness");
                }
            }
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
                if (engine == BenchmarkEngine.HYPERRAFT) {
                    for (String method : java.util.List.of(
                            "io.hyperraft.runtime.replica.ReplicaTurnBudget.begin",
                            "io.hyperraft.runtime.replica.ReplicaTurnBudget.appendOpportunity",
                            "io.hyperraft.runtime.replica.ReplicaReadySignal.signal",
                            "io.hyperraft.transport.peer.PeerProtocolCodec$Encoding.writeTo",
                            "io.hyperraft.transport.aeron.peer.AeronFrameSender.trySend")) {
                        String owner = method.substring(0, method.lastIndexOf('.'));
                        try {
                            Class.forName(owner, false, getClass().getClassLoader());
                        } catch (ClassNotFoundException olderRuntime) {
                            continue;
                        }
                        assertTrue(leaves.stream().anyMatch(event -> event.getString("method").equals(method)),
                                "present runtime owner must be observed: " + method);
                    }
                }
                assertTrue(leaves.stream().anyMatch(event -> event.getString("method")
                        .equals("io.hyperraft.benchmark.account.AccountComputation.prepare")));
                assertTrue(leaves.stream().allMatch(event -> event.getLong("endNanos") >= event.getLong("startNanos")));
            }
        }
    }
}

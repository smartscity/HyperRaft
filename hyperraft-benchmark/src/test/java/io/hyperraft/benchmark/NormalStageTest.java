package io.hyperraft.benchmark;

import static org.junit.jupiter.api.Assertions.*;
import io.hyperraft.benchmark.account.AccountModel.Request;
import io.hyperraft.benchmark.account.AccountModel.Result;
import io.hyperraft.benchmark.diagnostics.AccountStageTrace;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.locks.LockSupport;
import jdk.jfr.consumer.RecordingFile;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * Fixed-operation three-replica trace coverage, not a timed throughput sample.
 */
@Timeout(90)
@EnabledIfSystemProperty(named = "hyperraft.diagnostics", matches = "true")
class NormalStageTest {
    private record Pending(long id, long started, CompletableFuture<Result> result) {}

    @ParameterizedTest
    @EnumSource(BenchmarkEngine.class)
    void completeNativeTimeline(BenchmarkEngine engine, @org.junit.jupiter.api.io.TempDir Path data) throws Exception {
        Path output = Path.of("build/normal-stage-fixtures", engine.name());
        Files.createDirectories(output);
        Path recording = output.resolve("stages.jfr");
        try (var target = AccountComparisonCase.open(engine, AccountComparisonTarget.Mode.NORMAL, data)) {
            try (var ignored = BenchmarkRecording.startStages(recording)) {
                for (int batch = 0; batch < 2; batch++) {
                    List<Pending> pending = new ArrayList<>();
                    for (int i = 1; i <= 64; i++) {
                        long id = batch * 64L + i;
                        int from = (int) (id % 2);
                        long started = System.nanoTime();
                        pending.add(new Pending(id, started, target.submit(target.groups().getFirst(),
                                new Request(id, from, 1 - from, 1), Duration.ofSeconds(25))));
                    }
                    long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
                    while (!pending.isEmpty() && System.nanoTime() < deadline) {
                        target.poll();
                        var iterator = pending.iterator();
                        while (iterator.hasNext()) {
                            Pending request = iterator.next();
                            if (request.result().isDone()) {
                                assertEquals(request.id(), request.result().join().id());
                                AccountStageTrace.emit("REQUEST", "", request.id(), 0, 0,
                                        request.started(), System.nanoTime());
                                iterator.remove();
                            }
                        }
                        LockSupport.parkNanos(100_000);
                    }
                    assertTrue(pending.isEmpty());
                }
                target.verify(Duration.ofSeconds(15));
            }
            AccountComparisonCase.verifyHistory(target, AccountComparisonTarget.Mode.NORMAL, 128);
        }
        var events = RecordingFile.readAllEvents(recording);
        assertFalse(events.stream().anyMatch(event -> event.getThread() != null
                && "SIGUSR2 handler".equals(event.getThread().getJavaName())));
        assertEquals(128, events.stream().filter(event -> event.getEventType().getName()
                .equals("io.hyperraft.AccountStage") && event.getString("stage").equals("REQUEST")).count());
        if (engine == BenchmarkEngine.HYPERRAFT && Boolean.getBoolean("benchmark.normalWriteProbes")) {
            if (Boolean.getBoolean("benchmark.admissionProbes")) {
                for (String stage : List.of("SERVER_SUBMIT", "MAILBOX_OFFER", "MAILBOX_DRAIN")) {
                    var points = events.stream().filter(event -> event.getEventType().getName()
                            .equals("io.hyperraft.AccountStage") && event.getString("stage").equals(stage))
                            .mapToLong(event -> event.getLong("requestId")).sorted().toArray();
                    assertArrayEquals(java.util.stream.LongStream.rangeClosed(1, 128).toArray(), points, stage);
                }
                assertAdmissionBatchBoundaries(events);
            }
            var probes = events.stream().filter(event -> event.getEventType().getName()
                    .equals("io.hyperraft.NormalWriteProbe")).toList();
            assertTrue(probes.stream().anyMatch(event -> event.getString("stage").equals("APPLY_BATCH")
                    && event.getLong("count") > 0));
            assertTrue(probes.stream().anyMatch(event -> event.getString("stage").equals("APPLY_QUEUE")
                    && event.getLong("queueWaitNanos") >= 0));
            assertFalse(probes.stream().anyMatch(event -> event.getBoolean("failed")));
            if (Boolean.getBoolean("benchmark.replicationProbes")) {
                var peers = events.stream().filter(event -> event.getEventType().getName()
                        .equals("io.hyperraft.PeerReplicationProbe")).toList();
                assertFalse(peers.stream().anyMatch(event -> event.getString("stage").equals("PROBE_FAILED")));
                assertEquals(256, peers.stream().filter(event -> event.getString("stage").equals("PREPARE"))
                        .mapToLong(event -> event.getLong("lastIndex") - event.getLong("firstIndex") + 1).sum());
                assertTrue(peers.stream().anyMatch(event -> event.getString("stage").equals("TRACK")
                        && event.getLong("lastIndex") >= event.getLong("firstIndex")));
                assertTrue(peers.stream().anyMatch(event -> event.getString("stage").equals("ACK")
                        && (event.getString("status").equals("ADVANCED")
                                || event.getString("status").equals("DEFERRED"))),
                        "a valid remote ACK may precede local durability; history verification still requires Apply");
                assertTrue(probes.stream().anyMatch(event ->
                        (event.getString("stage").equals("REPLICATION_READ")
                                || event.getString("stage").equals("REPLICATION_MEMORY")
                                || event.getString("stage").equals("REPLICATION_ACCEPTED_MEMORY"))
                                && event.getLong("count") > 0), "cold or memory batch must be observed");
                assertTrue(probes.stream().anyMatch(event ->
                        event.getString("stage").equals("REPLICATION_ACCEPTED_MEMORY")),
                        "the accepted-memory observer must match the actual five-argument method");
                for (String stage : List.of("STORAGE_ENQUEUE_APPEND", "STORAGE_COMPLETE")) {
                    assertTrue(probes.stream().anyMatch(event -> event.getString("stage").equals(stage)), stage);
                }
            }
        }
        if (Boolean.getBoolean("benchmark.sendPathProbes")) {
            var sendPath = events.stream().filter(event -> event.getEventType().getName()
                    .equals("io.hyperraft.SendPathProbe")).toList();
            assertFalse(sendPath.isEmpty(), "deep path must be observed");
            assertFalse(sendPath.stream().anyMatch(event -> event.getBoolean("failed")),
                    "probe failures invalidate the fixture");
            List<String> required = engine == BenchmarkEngine.HYPERRAFT
                    ? List.of("WINDOW", "QUEUE_STATE", "H_PUMP", "H_PUBLICATION",
                            "io.hyperraft.runtime.replica.ReplicaAgent.step")
                    : List.of("J_PREPARATION", "J_PUBLICATION",
                            "com.alipay.sofa.jraft.storage.impl.LogManagerImpl.appendEntries");
            for (String stage : required) {
                assertTrue(sendPath.stream().anyMatch(event -> stage.equals(event.getString("stage"))), stage);
            }
        }
        Files.writeString(output.resolve("fixture.json"), BenchmarkReporter.json(Map.of(
                "engine", engine.name(), "successful", 128, "status", "PASS")));
    }

    private static void assertAdmissionBatchBoundaries(List<jdk.jfr.consumer.RecordedEvent> events) {
        var drains = new java.util.HashMap<Long, jdk.jfr.consumer.RecordedEvent>();
        var offers = new java.util.HashMap<Long, Long>();
        var idsByIndex = new java.util.HashMap<Long, Long>();
        for (var event : events) {
            if (!event.getEventType().getName().equals("io.hyperraft.AccountStage")) {
                continue;
            }
            String stage = event.getString("stage");
            if (List.of("SERVER_SUBMIT", "MAILBOX_OFFER", "MAILBOX_DRAIN").contains(stage)) {
                assertEquals(2, event.getInt("admissionSchema"));
            }
            if (stage.equals("MAILBOX_DRAIN")) {
                drains.put(event.getLong("requestId"), event);
            } else if (stage.equals("MAILBOX_OFFER")) {
                offers.put(event.getLong("requestId"), event.getLong("startNanos"));
            } else if (stage.equals("BIND")) {
                idsByIndex.put(event.getLong("firstIndex"), event.getLong("requestId"));
            }
        }
        var covered = new java.util.HashSet<Long>();
        for (var batch : events) {
            if (!batch.getEventType().getName().equals("io.hyperraft.WriteStage")
                    || !batch.getString("stage").equals("RESERVED")) {
                continue;
            }
            Long common = null;
            for (long index = batch.getLong("firstIndex"); index <= batch.getLong("lastIndex"); index++) {
                long id = idsByIndex.get(index);
                var drain = drains.get(id);
                long boundary = drain.getLong("batchDrainedNanos");
                assertTrue(boundary >= offers.get(id));
                assertTrue(boundary <= drain.getLong("startNanos"));
                assertEquals(batch.getThread().getJavaThreadId(), drain.getThread().getJavaThreadId());
                assertTrue(covered.add(id), "one reservation per observed request");
                if (common == null) {
                    common = boundary;
                } else {
                    assertEquals(common.longValue(), boundary, "one timestamp before the entire observation loop");
                }
            }
        }
        assertEquals(drains.keySet(), covered);
    }

    @ParameterizedTest
    @EnumSource(BenchmarkEngine.class)
    void fixedWorkCaseKeepsExactly128Requests(BenchmarkEngine engine,
            @org.junit.jupiter.api.io.TempDir Path data) throws Exception {
        String old = System.getProperty("benchmark.stage.requests");
        System.setProperty("benchmark.stage.requests", "128");
        Path output = Path.of("build/fixed-stage-case-fixtures", engine.name());
        try {
            NormalStageCase.main(new String[] {engine.name(), output.toString(), data.toString()});
            try (var files = Files.walk(output)) {
                var recordings = files.filter(path -> path.getFileName().toString().equals("stages.jfr")).toList();
                assertFalse(recordings.isEmpty());
                var events = RecordingFile.readAllEvents(recordings.getLast());
                assertEquals(128, events.stream().filter(event -> event.getEventType().getName()
                        .equals("io.hyperraft.AccountStage") && event.getString("stage").equals("REQUEST")).count());
            }
        } finally {
            if (old == null) {
                System.clearProperty("benchmark.stage.requests");
            } else {
                System.setProperty("benchmark.stage.requests", old);
            }
        }
    }

    @org.junit.jupiter.api.Test
    void retrievalProbeDistinguishesColdReadsFromImmutableCacheHits(
            @org.junit.jupiter.api.io.TempDir Path data) throws Exception {
        var node = new io.hyperraft.core.identity.NodeId("probe-node");
        var group = new io.hyperraft.core.identity.GroupId("probe-group");
        var first = new io.hyperraft.core.log.LogEntry(1, 1, new byte[] {1, 2});
        var original = new io.hyperraft.storage.log.FileLogStorage(data, node, group);
        original.append(first);
        original.commit(1);
        var reopened = new io.hyperraft.storage.log.FileLogStorage(data, node, group);
        Path recording = data.resolve("read-probe.jfr");
        try (var ignored = BenchmarkRecording.startStages(recording)) {
            assertEquals(first, reopened.entry(1).orElseThrow());
            assertEquals(first, reopened.entry(1).orElseThrow());
            reopened.append(java.util.stream.LongStream.rangeClosed(2, 260)
                    .mapToObj(index -> new io.hyperraft.core.log.LogEntry(index, 1, new byte[] {3})).toList());
        }
        var probes = RecordingFile.readAllEvents(recording).stream()
                .filter(event -> event.getEventType().getName().equals("io.hyperraft.NormalWriteProbe"))
                .toList();
        var reads = probes.stream().filter(event -> event.getString("stage").equals("SEGMENT_READ")).toList();
        assertEquals(1, reads.size());
        assertEquals(1, reads.getFirst().getLong("count"));
        assertEquals(35, reads.getFirst().getLong("bytes"));
        assertTrue(probes.stream().anyMatch(event -> event.getString("stage").equals("CACHE_EVICTION")));
        assertFalse(probes.stream().anyMatch(event -> event.getBoolean("failed")));
    }

}

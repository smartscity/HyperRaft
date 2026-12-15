package io.hyperraft.benchmark;

import static org.junit.jupiter.api.Assertions.*;
import io.hyperraft.benchmark.account.AccountCodec;
import io.hyperraft.benchmark.account.AccountLoadTarget;
import io.hyperraft.benchmark.account.AccountStateMachine;
import io.hyperraft.benchmark.account.AccountModel.Request;
import io.hyperraft.benchmark.account.AccountModel.Result;
import io.hyperraft.benchmark.account.AccountModel.Status;
import io.hyperraft.core.identity.GroupId;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Fixed-work correctness and deterministic overload accounting, without timing claims.
 */
class NormalMatrixTest {
    @Test
    void followerCatchingUpDuringComparisonCannotHideAnotherLaggingFollower() {
        var first = new AccountStateMachine(MatrixAccountFleet.BALANCE);
        var second = new AccountStateMachine(MatrixAccountFleet.BALANCE);
        var leader = new AccountStateMachine(MatrixAccountFleet.BALANCE);
        var transfer = new Request(1, 1, 0, 1);
        leader.apply(transfer);
        var replicas = new java.util.AbstractList<AccountStateMachine>() {
            @Override
            public int size() {
                return 3;
            }

            @Override
            public AccountStateMachine get(int index) {
                if (index == 2 && first.snapshot().revision() == 0) {
                    first.apply(transfer);
                }
                return List.of(first, second, leader).get(index);
            }
        };
        assertFalse(HyperRaftMatrixFleet.replicasAgree(leader, replicas));
        replicas.get(2);
        assertFalse(HyperRaftMatrixFleet.replicasAgree(leader, replicas));
        second.apply(transfer);
        assertTrue(HyperRaftMatrixFleet.replicasAgree(leader, replicas));
    }

    @ParameterizedTest
    @ValueSource(ints = {29, 4096, 32768})
    void paddingPreservesCommandsAndRejectsMalformedBytes(int size) {
        var codec = new AccountPayloadCodec(size);
        var request = new Request(1, 1, 0, 1);
        var bytes = codec.encode(request);
        assertEquals(size, bytes.length);
        assertEquals(request, codec.decode(bytes));
        assertArrayEquals(new AccountCodec().encode(request), java.util.Arrays.copyOf(bytes, 29));
        assertThrows(IllegalArgumentException.class, () -> codec.decode(java.util.Arrays.copyOf(bytes, size - 1)));
        if (size > 29) {
            bytes[size - 1] = 1;
            assertThrows(IllegalArgumentException.class, () -> codec.decode(bytes));
        }
    }

    @Test
    void scenarioRejectsBoundsBeforeStartingNodes() {
        assertThrows(IllegalArgumentException.class, () -> new MatrixScenario("bad", 5, 29, 64, 4096, 0, 0, 32));
        assertEquals(256, new MatrixScenario("wide", 1, 29, 256, 4096, 0, 0, 32).inflight());
        assertThrows(IllegalArgumentException.class, () -> new MatrixScenario("bad", 1, 29, 257, 4096, 0, 0, 32));
        assertThrows(IllegalArgumentException.class,
                () -> new FixedAccountDriver().drive(new FakeTarget(1, 1, false), 512, 1, 257, 0));
        assertThrows(IllegalArgumentException.class, () -> new AccountPayloadCodec(32769));
    }

    @Test
    void wideDriverReclaimsCallbacksBeforeRefill() {
        var target = new FakeTarget(1, 1, false);
        target.deferRelease = true;
        var clock = new AtomicLong();
        var result = new FixedAccountDriver(clock::get, () -> clock.addAndGet(1_000_000))
                .drive(target, 513, 1, 256, 0);
        assertTrue(result.valid());
        assertEquals(513, result.rows().size());
        assertEquals(256, result.pendingHighWater());
        assertEquals(256, target.highWater);
        assertEquals(Map.of("group-1", 513L), result.issuedPerGroup());
    }

    @Test
    void closedWorkRetainsAllIntentionsAndContiguousIds() {
        var clock = new AtomicLong();
        var target = new FakeTarget(2, 1, false);
        var result = new FixedAccountDriver(clock::get, () -> clock.addAndGet(1_000_000))
                .drive(target, 19, 8, 3, 0);
        assertTrue(result.valid());
        assertEquals(38, result.rows().size());
        assertEquals(3, result.pendingHighWater());
        assertEquals(Map.of("group-1", 19L, "group-2", 19L), result.issuedPerGroup());
        assertTrue(result.rows().stream().allMatch(row -> row.outcome().equals("SUCCESS")
                && row.request() >= 8 && row.request() <= 26));
    }

    @Test
    void fixedArrivalKeepsDriverDropsSeparateAndDoesNotCreateBusinessIdHoles() {
        var clock = new AtomicLong();
        var target = new FakeTarget(1, 10, false);
        var result = new FixedAccountDriver(clock::get, () -> clock.addAndGet(1_000_000))
                .drive(target, 20, 1, 2, 1000);
        assertTrue(result.valid());
        assertEquals(20, result.rows().size());
        assertEquals(2, result.pendingHighWater());
        assertTrue(result.rows().stream().anyMatch(row -> row.outcome().equals("DRIVER_DROP")));
        assertTrue(BenchmarkReporter.json(result.evidence()).contains("\"issuedNanos\":-1"));
        assertFalse(BenchmarkReporter.json(result.evidence()).contains("UNKNOWN"));
        var success = result.rows().stream().filter(row -> row.outcome().equals("SUCCESS")).toList();
        for (int i = 0; i < success.size(); i++) {
            assertEquals(i + 1, success.get(i).request());
        }
        for (int i = 0; i < result.rows().size(); i++) {
            assertEquals(i * 1_000_000L, result.rows().get(i).scheduledNanos());
        }
    }

    @Test
    void acceptedFailureInvalidatesSampleWithoutLosingRows() {
        var clock = new AtomicLong();
        var result = new FixedAccountDriver(clock::get, () -> clock.addAndGet(1_000_000))
                .drive(new FakeTarget(1, 1, true), 7, 1, 2, 0);
        assertFalse(result.valid());
        assertEquals(7, result.rows().size());
        assertTrue(result.rows().stream().allMatch(row -> row.outcome().equals("FAILED")));
    }

    @Test
    void incorrectBalancesOrVersionFailAnOtherwiseSuccessfulTransfer() {
        long balance = MatrixAccountFleet.BALANCE;
        for (Result wrong : List.of(
                new Result(9, Status.SUCCESS, balance, balance + 1, 9),
                new Result(9, Status.SUCCESS, balance - 1, balance, 9),
                new Result(9, Status.SUCCESS, balance - 1, balance + 1, 8))) {
            var clock = new AtomicLong();
            var target = new FakeTarget(1, 1, false);
            target.response = value -> value.id() == 9 ? wrong : value;
            var result = new FixedAccountDriver(clock::get, () -> clock.addAndGet(1_000_000))
                    .drive(target, 3, 8, 2, 0);
            assertFalse(result.valid());
            assertEquals(List.of("SUCCESS", "FAILED", "SUCCESS"),
                    result.rows().stream().map(FixedAccountDriver.Row::outcome).toList());
            assertTrue(result.rows().get(1).failure().contains(wrong.toString()));
            assertEquals(1_000_000, result.rows().get(1).completedNanos());
            assertEquals(Map.of("group-1", 3L), result.issuedPerGroup());
        }
    }

    @Test
    void unfinishedAcceptedWorkHasExplicitUnknownOutcomeAndUnissuedRows() {
        var clock = new AtomicLong();
        var result = new FixedAccountDriver(clock::get, () -> clock.addAndGet(31_000_000_000L))
                .drive(new FakeTarget(1, Integer.MAX_VALUE, false), 5, 1, 2, 0);
        assertFalse(result.valid());
        assertEquals(5, result.rows().size());
        assertEquals(2, result.rows().stream().filter(row -> row.outcome().equals("TIMEOUT")).count());
        assertEquals(3, result.rows().stream().filter(row -> row.outcome().equals("NOT_ISSUED")).count());
    }

    @ParameterizedTest
    @EnumSource(BenchmarkEngine.class)
    @Timeout(120)
    void nativeFourGroupsShareNodesAndVerifyLargePayloadHistory(BenchmarkEngine engine, @TempDir Path root) {
        try (var fleet = MatrixAccountFleet.open(engine, root, 4, 32768)) {
            assertEquals(4, fleet.groups().size());
            var driver = new FixedAccountDriver();
            var preload = driver.drive(fleet, 8, 1, 16, 0);
            assertTrue(preload.valid());
            fleet.verify(Duration.ofSeconds(20));
            fleet.verifyHistory(preload.issuedPerGroup());
            var before = fleet.committed();
            var measured = driver.drive(fleet, 24, 9, 64, 0);
            assertTrue(measured.valid(), measured.rows().toString());
            assertEquals(96, measured.rows().size());
            fleet.verify(Duration.ofSeconds(20));
            fleet.verifyHistory(Map.of("group-1", 32L, "group-2", 32L, "group-3", 32L, "group-4", 32L));
            for (var group : fleet.groups()) {
                assertEquals(24, fleet.committed().get(group.value()) - before.get(group.value()));
                assertEquals(3, fleet.machines(group).size());
            }
            assertEquals(4, fleet.nativeSettings().get("groups"));
            assertEquals(3, fleet.nativeSettings().get("nodes"));
        }
    }

    @ParameterizedTest
    @EnumSource(BenchmarkEngine.class)
    @Timeout(120)
    void caseExportsFixedWorkAndResourceEvidence(BenchmarkEngine engine, @TempDir Path root) throws Exception {
        var output = Path.of("build/matrix-case-fixtures", engine.name()).toAbsolutePath();
        NormalMatrixCase.main(new String[] {engine.name(), output.toString(), root.toString(),
                "correctness-fixture", "1", "29", "16", "24", "8", "0", "32"});
        try (var files = java.nio.file.Files.walk(output)) {
            assertTrue(files.anyMatch(path -> path.getFileName().toString().equals("matrix.json")));
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2, 4, 8})
    @Timeout(120)
    void nativeReplicationWindowsPreserveCompleteHistory(int window, @TempDir Path root) {
        String previous = System.getProperty("benchmark.replication.requests");
        System.setProperty("benchmark.replication.requests", Integer.toString(window));
        try (var fleet = MatrixAccountFleet.open(BenchmarkEngine.HYPERRAFT, root, 1, 4096)) {
            var result = new FixedAccountDriver().drive(fleet, 128, 1, 64, 0);
            assertTrue(result.valid(), result.rows().toString());
            fleet.verify(Duration.ofSeconds(20));
            fleet.verifyHistory(result.issuedPerGroup());
            assertEquals(128, result.rows().size());
            assertEquals(window, fleet.nativeSettings().get("replicationWindowRequested"));
            var mismatch = assertThrows(IllegalStateException.class,
                    () -> fleet.verifyHistory(Map.of("group-1", 129L)));
            assertTrue(mismatch.getMessage().contains("replicaIndex=0"));
            assertTrue(mismatch.getMessage().contains("expected=129, revision=128"));
        } finally {
            if (previous == null) {
                System.clearProperty("benchmark.replication.requests");
            } else {
                System.setProperty("benchmark.replication.requests", previous);
            }
        }
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({
            "true,false,false,false,false", "false,true,false,false,false", "true,true,false,false,false",
            "true,true,true,false,false", "true,false,true,false,false",
            "true,true,true,true,false", "true,false,true,true,false",
            "true,true,true,true,true", "true,false,true,true,true"
    })
    @Timeout(120)
    @org.junit.jupiter.api.parallel.ResourceLock(org.junit.jupiter.api.parallel.Resources.SYSTEM_PROPERTIES)
    void orderedWriteOptInPreservesEveryAppliedTransferAcrossThreeReplicas(
            boolean ordered, boolean journal, boolean pipeline, boolean tuned, boolean lookahead,
            @TempDir Path root) {
        String option = "hyperraft.experimental.orderedWrites";
        String storage = "hyperraft.experimental.journalV2";
        String previous = System.setProperty(option, Boolean.toString(ordered));
        String priorStorage = System.setProperty(storage, Boolean.toString(journal));
        String grouping = "hyperraft.experimental.writePipeline";
        String priorGrouping = System.setProperty(grouping, Boolean.toString(pipeline));
        var tuning = new java.util.LinkedHashMap<String, String>();
        for (String key : List.of("adaptiveAck", "efficientDispatch", "followerCoalescing", "batchPolicy")) {
            tuning.put(key, System.setProperty("hyperraft.experimental." + key, Boolean.toString(tuned)));
        }
        var additional = List.of("multiReserve", "commitSharing", "replicaIdle", "applyWakeup");
        for (String key : additional) {
            tuning.put(key, System.setProperty("hyperraft.experimental." + key, Boolean.toString(lookahead)));
        }
        try (var fleet = MatrixAccountFleet.open(BenchmarkEngine.HYPERRAFT, root, 1, 29)) {
            var settings = fleet.nativeSettings();
            tuning.keySet().forEach(key -> assertEquals(additional.contains(key) ? lookahead : tuned,
                    settings.get(key), key));
            assertEquals(pipeline, fleet.nativeSettings().get("writePipeline"));
            assertEquals(journal, fleet.nativeSettings().get("journalV2"));
            assertEquals(ordered, fleet.nativeSettings().get("orderedWrites"));
            var result = new FixedAccountDriver().drive(fleet, 128, 1, 64, 0);
            assertTrue(result.valid(), result.rows().toString());
            assertEquals(Map.of("group-1", 128L), result.issuedPerGroup());
            fleet.verify(Duration.ofSeconds(20));
            fleet.verifyHistory(result.issuedPerGroup());
        } finally {
            restoreProperty(option, previous);
            restoreProperty(storage, priorStorage);
            restoreProperty(grouping, priorGrouping);
            tuning.forEach((key, value) -> restoreProperty("hyperraft.experimental." + key, value));
        }
    }

    /**
     * A larger backlog than the timing runs allows two complete successors
     * behind an active batch. Manual worker tests verify their exact order.
     */
    @ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({"HYPERRAFT,128,false", "HYPERRAFT,256,false",
            "JRAFT,256,false", "HYPERRAFT,128,true", "HYPERRAFT,256,true"})
    @Timeout(120)
    @org.junit.jupiter.api.parallel.ResourceLock(org.junit.jupiter.api.parallel.Resources.SYSTEM_PROPERTIES)
    void wideLookaheadPreservesEveryReceiptAcrossThreeReplicas(BenchmarkEngine engine, int limit,
                                                              boolean cost, @TempDir Path root) {
        var previous = new java.util.LinkedHashMap<String, String>();
        var experiments = List.of("compactEncoding", "leanPolling", "commitCarry");
        for (String key : List.of("orderedWrites", "journalV2", "writePipeline", "adaptiveAck",
                "batchPolicy", "followerCoalescing", "efficientDispatch", "multiReserve",
                "commitSharing", "applyWakeup", "replicaIdle", "peerFanout")) {
            String name = "hyperraft.experimental." + key;
            previous.put(name, System.setProperty(name, "true"));
        }
        for (String key : List.of("applyBatchRead", "pairedAcks")) {
            String name = "hyperraft.experimental." + key;
            previous.put(name, System.setProperty(name, Boolean.toString(!cost)));
        }
        for (String key : experiments) {
            String name = "hyperraft.experimental." + key;
            previous.put(name, System.setProperty(name, Boolean.toString(cost)));
        }
        String window = "benchmark.replication.requests";
        previous.put(window, System.setProperty(window, "2"));
        previous.put("benchmark.alignJraft", System.setProperty("benchmark.alignJraft", "true"));
        String alignment = "benchmark.replication.windowAlignment";
        previous.put(alignment, System.setProperty(alignment, "EFFECTIVE_V1"));
        try (var fleet = MatrixAccountFleet.open(engine, root, 1, 29)) {
            if (engine == BenchmarkEngine.HYPERRAFT) {
                var actual = fleet.nativeSettings();
                assertEquals(true, actual.get("peerFanout"));
                assertEquals(!cost, actual.get("applyBatchRead"));
                assertEquals(!cost, actual.get("pairedAcks"));
                for (String option : experiments) {
                    assertEquals(cost, actual.get(option), option);
                }
            }
            var result = new FixedAccountDriver().drive(fleet, 384, 1, limit, 0);
            assertTrue(result.valid(), result.rows().toString());
            assertEquals(limit, result.pendingHighWater());
            assertEquals(Map.of("group-1", 384L), result.issuedPerGroup());
            fleet.verify(Duration.ofSeconds(20));
            fleet.verifyHistory(result.issuedPerGroup());
        } finally {
            previous.forEach(NormalMatrixTest::restoreProperty);
        }
    }

    private static void restoreProperty(String name, String previous) {
        if (previous == null) {
            System.clearProperty(name);
        } else {
            System.setProperty(name, previous);
        }
    }

    @Test
    void unavailableAndDecreasingCountersStayUnknown() {
        assertEquals(Map.of("a", 4L, "b", "UNKNOWN", "c", "UNKNOWN"), MatrixResources.delta(
                Map.of("a", 1L, "b", 10L, "c", "UNKNOWN"), Map.of("a", 5L, "b", 9L, "c", 2L)));
    }

    private static final class FakeTarget implements AccountLoadTarget {
        private record Waiting(Request request, CompletableFuture<Result> result) {}
        private final List<GroupId> groups;
        private final int every;
        private final boolean fail;
        private final List<Waiting> pending = new ArrayList<>();
        private UnaryOperator<Result> response = UnaryOperator.identity();
        private int polls;
        private boolean deferRelease;
        private int highWater;

        FakeTarget(int groups, int every, boolean fail) {
            this.groups = java.util.stream.IntStream.rangeClosed(1, groups)
                    .mapToObj(i -> new GroupId("group-" + i)).toList();
            this.every = every;
            this.fail = fail;
        }

        @Override
        public List<GroupId> groups() {
            return groups;
        }

        @Override
        public CompletableFuture<Result> submit(GroupId group, Request request, Duration timeout) {
            var result = new CompletableFuture<Result>();
            pending.add(new Waiting(request, result));
            highWater = Math.max(highWater, pending.size());
            return result;
        }

        @Override
        public boolean poll() {
            if (++polls % every != 0) {
                return false;
            }
            pending.removeIf(write -> write.result().isDone());
            for (var write : pending) {
                if (fail) {
                    write.result().completeExceptionally(new IllegalStateException("injected native failure"));
                } else {
                    long id = write.request().id();
                    long balance = MatrixAccountFleet.BALANCE;
                    write.result().complete(response.apply(new Result(id, Status.SUCCESS,
                            balance - id % 2, balance + id % 2, id)));
                }
            }
            if (!deferRelease) {
                pending.clear();
            }
            return true;
        }

        @Override
        public void verify(Duration timeout) {}

        @Override
        public void close() {}
    }
}

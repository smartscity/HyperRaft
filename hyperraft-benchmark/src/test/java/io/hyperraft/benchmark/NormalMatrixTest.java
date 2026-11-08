package io.hyperraft.benchmark;

import static org.junit.jupiter.api.Assertions.*;
import io.hyperraft.benchmark.account.AccountCodec;
import io.hyperraft.benchmark.account.AccountLoadTarget;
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
    void historyAgreementDoesNotRereadMovingReference() {
        var reference = new io.hyperraft.benchmark.account.AccountStateMachine(MatrixAccountFleet.BALANCE);
        var lagging = new io.hyperraft.benchmark.account.AccountStateMachine(MatrixAccountFleet.BALANCE);
        var advanced = new io.hyperraft.benchmark.account.AccountStateMachine(MatrixAccountFleet.BALANCE);
        var request = new Request(1, 1, 0, 1);
        advanced.apply(request);
        List<io.hyperraft.benchmark.account.AccountStateMachine> replicas = new java.util.AbstractList<>() {
            @Override
            public io.hyperraft.benchmark.account.AccountStateMachine get(int index) {
                if (index == 2 && reference.snapshot().revision() == 0) {
                    reference.apply(request);
                }
                return switch (index) {
                    case 0 -> reference;
                    case 1 -> lagging;
                    case 2 -> advanced;
                    default -> throw new IndexOutOfBoundsException(index);
                };
            }

            @Override
            public int size() {
                return 3;
            }
        };
        assertFalse(HyperRaftMatrixFleet.historiesAgree(replicas));
        assertEquals(0, lagging.snapshot().revision());
        lagging.apply(request);
        assertTrue(HyperRaftMatrixFleet.historiesAgree(replicas));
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
        assertThrows(IllegalArgumentException.class, () -> new MatrixScenario("bad", 1, 29, 129, 4096, 0, 0, 32));
        assertThrows(IllegalArgumentException.class, () -> new AccountPayloadCodec(32769));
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
        } finally {
            if (previous == null) {
                System.clearProperty("benchmark.replication.requests");
            } else {
                System.setProperty("benchmark.replication.requests", previous);
            }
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
        private int polls;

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
            return result;
        }

        @Override
        public boolean poll() {
            if (++polls % every != 0) {
                return false;
            }
            for (var write : pending) {
                if (fail) {
                    write.result().completeExceptionally(new IllegalStateException("injected native failure"));
                } else {
                    write.result().complete(new Result(write.request().id(), Status.SUCCESS, 0, 0, 0));
                }
            }
            pending.clear();
            return true;
        }

        @Override
        public void verify(Duration timeout) {}

        @Override
        public void close() {}
    }
}

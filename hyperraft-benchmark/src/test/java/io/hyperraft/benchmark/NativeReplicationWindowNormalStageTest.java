package io.hyperraft.benchmark;

import static org.junit.jupiter.api.Assertions.*;

import io.hyperraft.benchmark.account.AccountModel.Request;
import io.hyperraft.benchmark.account.AccountModel.Result;
import io.hyperraft.benchmark.account.AccountModel.Status;
import io.hyperraft.consensus.leadership.ReplicaRole;
import io.hyperraft.core.identity.GroupId;
import java.nio.file.Path;
import java.nio.file.Files;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;

/**
 * Qualifies effective native data windows using real three-node business writes.
 *
 * <p>This fixed-work correctness test has no performance score. The 128 writes
 * exceed two maximum 32-entry RPCs, so a third eligible batch is required while
 * successful ACKs are held. Both engines run their ordinary sender unchanged.
 * Probe/heartbeat traffic and retries are excluded from unique data occupancy.
 */
@Timeout(90)
@EnabledIfSystemProperty(named = "hyperraft.diagnostics", matches = "true")
final class NativeReplicationWindowNormalStageTest {
    private static final int REQUESTS = 128;
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(20);
    private static final long HOLD_LIMIT_NANOS = Duration.ofMillis(250).toNanos();

    private record Qualification(Map<String, NativeWindowProbe.PeerSnapshot> peers,
                                 List<Map<String, Object>> nativeRefusal, long heldNanos) {}

    @Test
    void hyperraftNativeTwoSaturatesAtTwoAndCompletesAfterAckRelease(@TempDir Path root) throws Exception {
        Path receipt = receipt("hyperraft");
        Files.deleteIfExists(receipt);
        Map<String, Object> evidence;
        try (var properties = alignedProperties();
             var fleet = new HyperRaftMatrixFleet(root.resolve("hyperraft"), 1, 29);
             var probe = new NativeWindowProbe()) {
            var nativeFleet = (BenchmarkNodeFleet) NativeWindowProbe.field(fleet, "fleet");
            GroupId group = fleet.groups().getFirst();
            var leader = nativeFleet.servers().stream()
                    .filter(server -> server.view(group).role() == ReplicaRole.LEADER).findFirst().orElseThrow();
            assertEquals(2, leader.config().replication().maxRequests());
            assertEquals(96 * 1024, leader.config().replication().maxBytes());
            setup(fleet, group);
            long term = leader.view(group).currentTerm();
            long before = leader.view(group).lastLogIndex();
            nativeFleet.servers().forEach(server -> probe.attachHyperRaft(server, group));
            var results = submit(fleet, group);
            var snapshot = qualifyHeld(probe, () -> probe.hyperraftAcceptedIndex(leader, group), before, results);
            assertEquals(term, leader.view(group).currentTerm(), "qualification must not span a new term");
            probe.close();
            verifyResults(fleet, group, results);
            assertEquals(term, leader.view(group).currentTerm());
            evidence = evidence("HYPERRAFT", 2, snapshot, before, before + REQUESTS, root);
        }
        writeReceipt(receipt, evidence);
    }

    @Test
    void jraftNativeOneSaturatesAtTwoAndCompletesAfterAckRelease(@TempDir Path root) throws Exception {
        Path receipt = receipt("jraft");
        Files.deleteIfExists(receipt);
        Map<String, Object> evidence;
        try (var properties = alignedProperties();
             var fleet = new JraftMatrixFleet(root.resolve("jraft"), 1, 29);
             var probe = new NativeWindowProbe()) {
            GroupId group = fleet.groups().getFirst();
            @SuppressWarnings("unchecked")
            var nodes = (List<JraftAccountNode>) NativeWindowProbe.field(fleet, "nodes");
            var leader = nodes.stream().map(node -> node.replica(group))
                    .filter(replica -> replica.node().isLeader()).findFirst().orElseThrow();
            var options = leader.node().getOptions().getRaftOptions();
            assertTrue(options.isReplicatorPipeline());
            assertEquals(1, options.getMaxReplicatorInflightMsgs());
            assertEquals(32, options.getMaxEntriesSize());
            assertEquals(49152, options.getMaxBodySize());
            setup(fleet, group);
            long term = leader.machine().term();
            long before = leader.node().getLastLogIndex();
            probe.attachJraft(leader);
            var results = submit(fleet, group);
            var snapshot = qualifyHeld(probe, () -> leader.node().getLastLogIndex(), before, results);
            assertEquals(term, leader.machine().term(), "qualification must not span a new term");
            probe.close();
            verifyResults(fleet, group, results);
            assertEquals(term, leader.machine().term());
            evidence = evidence("JRAFT", 1, snapshot, before, before + REQUESTS, root);
        }
        writeReceipt(receipt, evidence);
    }

    private static List<CompletableFuture<Result>> submit(MatrixAccountFleet fleet, GroupId group) {
        var results = new ArrayList<CompletableFuture<Result>>();
        for (int id = 2; id <= REQUESTS + 1; id++) {
            results.add(fleet.submit(group, new Request(id, 0, 1, 1), REQUEST_TIMEOUT));
        }
        return List.copyOf(results);
    }

    /**
     * Completes one identical setup write before installing the window gate.
     * This correctness fixture is neither a cold-first-write nor a timed sample.
     */
    private static void setup(MatrixAccountFleet fleet, GroupId group) throws Exception {
        Result result = fleet.submit(group, new Request(1, 0, 1, 1), REQUEST_TIMEOUT)
                .get(20, TimeUnit.SECONDS);
        assertEquals(1, result.id());
        assertEquals(Status.SUCCESS, result.status());
        fleet.verify(Duration.ofSeconds(10));
        assertTrue(fleet.machines(group).stream().allMatch(machine -> machine.snapshot().receipts().size() == 1));
    }

    private static Qualification qualifyHeld(
            NativeWindowProbe probe, LongSupplier lastIndex, long before,
            List<CompletableFuture<Result>> results) {
        await(() -> {
            assertNull(probe.failure(), "native failure invalidates window qualification");
            assertTrue(results.stream().noneMatch(CompletableFuture::isCompletedExceptionally),
                    "all 128 business requests must be admitted by the real entry point");
            var observed = probe.snapshot();
            return observed.size() == 2 && lastIndex.getAsLong() >= before + REQUESTS
                    && observed.values().stream().allMatch(peer -> peer.ranges().size() >= 2
                            && peer.acknowledgements() >= 2);
        }, probe, "two data requests and ACKs per peer, with the third batch already admitted for replication");
        long observationEnd = System.nanoTime() + Duration.ofMillis(25).toNanos();
        while (System.nanoTime() < observationEnd) {
            requireBeforeRetry(probe);
            assertTrue(results.stream().noneMatch(CompletableFuture::isDone),
                    "both followers' data ACKs are withheld; no result may be acknowledged");
            assertEquals(2, probe.snapshot().size());
            probe.snapshot().values().forEach(peer -> assertEquals(2, peer.ranges().size(),
                    "the unchanged native sender must block the third eligible data request"));
            LockSupport.parkNanos(100_000);
        }
        requireBeforeRetry(probe);
        var nativeBounds = probe.nativeBounds();
        assertEquals(2, nativeBounds.size());
        for (var bound : nativeBounds) {
            assertEquals(2, bound.get("nativeInflights"));
            assertEquals(false, bound.get("allowsNextData"),
                    "native owner must refuse the next data batch: " + bound);
        }
        System.out.println("NATIVE_WINDOW_REFUSAL " + nativeBounds);
        var snapshot = probe.snapshot();
        for (var peer : snapshot.values()) {
            assertEquals(2, peer.ranges().size());
            assertEquals(2, peer.acknowledgements(), "real follower success must be received before release");
            assertEquals(0, peer.retries(), "qualification interval must not include retry traffic");
            assertTrue(peer.maxEntries() <= 32);
            assertTrue(peer.maxBodyBytes() <= 49152);
            var first = peer.ranges().get(0);
            var second = peer.ranges().get(1);
            assertEquals(first.term(), second.term());
            assertEquals(before + 1, first.first());
            assertEquals(first.last() + 1, second.first(), "two in-flight batches are contiguous");
            assertTrue(lastIndex.getAsLong() - second.last() >= 32,
                    "at least one full third batch is already available behind the saturated window");
        }
        return new Qualification(snapshot, nativeBounds, System.nanoTime() - probe.firstDataNanos());
    }

    private static void await(BooleanSupplier condition, NativeWindowProbe probe, String description) {
        long deadline = System.nanoTime() + Duration.ofSeconds(3).toNanos();
        while (!condition.getAsBoolean()) {
            requireBeforeRetry(probe);
            if (System.nanoTime() >= deadline) {
                fail(description + ": " + probe.snapshot());
            }
            LockSupport.parkNanos(100_000);
        }
    }

    private static void requireBeforeRetry(NativeWindowProbe probe) {
        long first = probe.firstDataNanos();
        if (first != 0) {
            assertTrue(System.nanoTime() - first < HOLD_LIMIT_NANOS,
                    "qualification must finish before the unchanged H 300ms retry and J 3s election: "
                            + probe.snapshot());
        }
    }

    private static void verifyResults(MatrixAccountFleet fleet, GroupId group,
            List<CompletableFuture<Result>> results) throws Exception {
        for (int i = 0; i < results.size(); i++) {
            Result result = results.get(i).get(20, TimeUnit.SECONDS);
            assertEquals(i + 2, result.id());
            assertEquals(Status.SUCCESS, result.status());
        }
        fleet.verify(Duration.ofSeconds(10));
        for (var machine : fleet.machines(group)) {
            var state = machine.snapshot();
            assertEquals(REQUESTS + 1, state.receipts().size());
            assertEquals(REQUESTS + 1, state.outbox().size());
            assertEquals(MatrixAccountFleet.BALANCE - REQUESTS - 1, state.accounts().get(0).balance());
            assertEquals(MatrixAccountFleet.BALANCE + REQUESTS + 1, state.accounts().get(1).balance());
        }
    }

    private static Map<String, Object> evidence(String engine, int nativeSetting,
            Qualification qualification, long before, long eligibleThrough, Path root) throws Exception {
        var environment = BenchmarkEnvironment.capture(root, BenchmarkEngine.valueOf(engine));
        var identity = new LinkedHashMap<String, Object>();
        for (String key : List.of("gitCommit", "gitDirty", "jdkVersion", "jdkVendor", "jvmArguments",
                "os", "architecture", "timestamp")) {
            identity.put(key, environment.get(key));
        }
        identity.put("hyperraftWindowClassSha256", classHash(
                "io/hyperraft/runtime/replica/PeerReplicationWindow.class"));
        identity.put("jraftReplicatorClassSha256", classHash("com/alipay/sofa/jraft/core/Replicator.class"));
        var agents = java.lang.management.ManagementFactory.getRuntimeMXBean().getInputArguments().stream()
                .filter(argument -> argument.startsWith("-javaagent:")).toList();
        assertEquals(1, agents.size(), "normalStageTest must use the one common harness agent");
        Path agentJar = Path.of(agents.getFirst().substring("-javaagent:".length()).split("=", 2)[0]);
        Path jraftJar = Path.of(com.alipay.sofa.jraft.core.Replicator.class.getProtectionDomain()
                .getCodeSource().getLocation().toURI());
        assertTrue(Files.isRegularFile(agentJar));
        assertTrue(Files.isRegularFile(jraftJar));
        identity.put("agentJarName", agentJar.getFileName().toString());
        identity.put("agentJarSha256", fileHash(agentJar));
        identity.put("jraftCoreJarName", jraftJar.getFileName().toString());
        identity.put("jraftCoreJarSha256", fileHash(jraftJar));
        var evidence = new LinkedHashMap<String, Object>();
        evidence.put("schemaVersion", "native-window-qualification-v1");
        evidence.put("status", "PASS");
        evidence.put("engine", engine);
        evidence.put("jraftVersion", "1.4.1");
        evidence.put("codec", "LEGACY");
        evidence.put("requestBytes", 29);
        evidence.put("setupRequests", 1);
        evidence.put("measuredPerformance", false);
        evidence.put("nativeConfiguredWindow", nativeSetting);
        evidence.put("effectiveDataWindow", 2);
        evidence.put("maxEntries", 32);
        evidence.put("maxBodyBytes", 49152);
        evidence.put("baseIndex", before);
        evidence.put("eligibleThrough", eligibleThrough);
        evidence.put("thirdFullBatchEligible", true);
        evidence.put("thirdDataRequestBlocked", true);
        evidence.put("releasedBusinessResults", REQUESTS);
        evidence.put("replicaStatesAgree", true);
        evidence.put("qualification", qualification);
        evidence.put("identity", identity);
        evidence.put("scope", "Fixed-work real three-node ACK-gate correctness; no timed score; LEGACY only");
        return evidence;
    }

    private static String classHash(String resource) throws Exception {
        try (var bytes = NativeReplicationWindowNormalStageTest.class.getClassLoader().getResourceAsStream(resource)) {
            assertNotNull(bytes, resource);
            return java.util.HexFormat.of().formatHex(
                    java.security.MessageDigest.getInstance("SHA-256").digest(bytes.readAllBytes()));
        }
    }

    private static String fileHash(Path path) throws Exception {
        return java.util.HexFormat.of().formatHex(
                java.security.MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(path)));
    }

    private static Path receipt(String engine) throws Exception {
        Path directory = Path.of("build", "native-window-qualification");
        Files.createDirectories(directory);
        return directory.resolve(engine + ".json");
    }

    private static void writeReceipt(Path receipt, Map<String, Object> evidence) throws Exception {
        Files.writeString(receipt, BenchmarkReporter.json(evidence) + "\n");
        System.out.println("NATIVE_WINDOW_QUALIFIED " + receipt.toAbsolutePath());
    }

    private static AutoCloseable alignedProperties() {
        Map<String, String> requested = Map.of("benchmark.alignJraft", "true",
                "benchmark.replication.requests", "2", "benchmark.append.entries", "32",
                "benchmark.replication.windowAlignment", "EFFECTIVE_V1", "benchmark.accountCodec", "LEGACY");
        var previous = new LinkedHashMap<String, String>();
        requested.forEach((key, value) -> {
            previous.put(key, System.getProperty(key));
            System.setProperty(key, value);
        });
        return () -> previous.forEach((key, value) -> {
            if (value == null) {
                System.clearProperty(key);
            } else {
                System.setProperty(key, value);
            }
        });
    }
}

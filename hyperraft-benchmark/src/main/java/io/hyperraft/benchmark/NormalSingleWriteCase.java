package io.hyperraft.benchmark;

import io.hyperraft.benchmark.diagnostics.AccountStageTrace;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Measures exactly the first business write after three replicas finish startup.
 *
 * <p>One invocation owns one fresh fleet and no warmup. Recording includes startup
 * so offline validation can reject unfinished initialization at issuance. The
 * readiness interval and replica verification are outside client latency.
 */
public final class NormalSingleWriteCase {
    private NormalSingleWriteCase() {
    }

    public static void main(String[] args) throws Exception {
        long startupStarted = System.nanoTime();
        if (args.length != 3) {
            throw new IllegalArgumentException("<HYPERRAFT|JRAFT> <output> <data>");
        }
        BenchmarkRecording.requireSupportedAccountDiagnostics();
        BenchmarkEngine engine = BenchmarkEngine.parse(args[0]);
        var reporter = new BenchmarkReporter(Path.of(args[1]), "normal-single", Path.of(args[2]), engine,
                Map.of("measurementVersion", "first-business-write-v1",
                        "executionMode", "NORMAL", "warmupRequests", 0,
                        "measuredRequests", 1, "inflight", 1,
                        "readinessStableMillis", 500,
                        "clientTransport", "embedded-server-ingress-no-client-rpc",
                        "latencyPolicy", "first-write-includes-cold-path;no-percentiles-or-capacity"));
        Map<String, Object> report = new LinkedHashMap<>();
        report.putAll(Map.of("status", "INVALID", "engine", engine.name(), "mode", "NORMAL",
                "nodes", 3, "groups", 1, "inflight", 1, "warmupRequests", 0, "preloadRequests", 0));
        report.put("diagnostic", Boolean.getBoolean("hyperraft.diagnostics"));
        report.put("atomicProbeProfile", Boolean.getBoolean("benchmark.atomicWriteProbes"));
        report.put("replicationWindowRequested", Integer.getInteger("benchmark.replication.requests", 1));
        report.put("accountHistory", io.hyperraft.benchmark.account.AccountHistoryPolicy.configured().name());
        report.put("accountCodec", AccountBenchmarkCodecs.metadata());
        try {
            try (var recording = BenchmarkRecording.startStages(reporter.directory().resolve("stages.jfr"));
                 var target = openPrepared(engine, report,
                         Files.createDirectories(reporter.dataDirectory().resolve("measure")))) {
                report.put("nativeSettings", target.nativeSettings());
                var baseline = SingleWriteReadiness.await(target, Duration.ofSeconds(20), Duration.ofMillis(500));
                report.put("baseline", baseline);
                report.put("startupStartedNanos", startupStarted);
                report.put("startupNanos", baseline.readyNanos() - startupStarted);
                report.put("emptyBusinessBefore", true);
                AccountStageTrace.emit("SINGLE_READY", "", 0, 0, 0,
                        baseline.stableStartNanos(), baseline.readyNanos());
                long before = target.committedIndex();
                var result = new FixedAccountDriver().drive(target, 1, 1, 1, 0);
                report.put("driver", result.evidence());
                if (result.rows().size() != 1 || !result.rows().getFirst().outcome().equals("SUCCESS")
                        || result.rows().getFirst().request() != 1 || result.pendingHighWater() != 1
                        || result.issuedPerGroup().values().stream().mapToLong(Long::longValue).sum() != 1) {
                    throw new IllegalStateException("single-write request accounting mismatch");
                }
                target.verify(Duration.ofSeconds(20));
                AccountComparisonCase.verifyHistory(target, AccountComparisonTarget.Mode.NORMAL, 1);
                long entries = target.committedIndex() - before;
                if (entries != 1) {
                    throw new IllegalStateException("single-write log accounting mismatch");
                }
                var row = result.rows().getFirst();
                report.put("e2eNanos", row.completedNanos() - row.issuedNanos());
                report.put("successful", 1);
                report.put("raftEntries", entries);
                report.put("after", SingleWriteReadiness.awaitCompletion(target::readiness,
                        baseline.snapshot(), Duration.ofSeconds(20)));
                report.put("replicaAgreement", "PASS");
                report.put("acknowledgedHistory", "PASS");
                report.put("calculationPlacement", "PASS");
                report.put("calculations", target.machines().stream().map(machine -> Map.of(
                        "preparedRequests", machine.preparedRequests(),
                        "applyCalculations", machine.commandCalculations())).toList());
            }
            // Export and target close must also succeed before this receipt is valid.
            report.put("status", "PASS");
        } finally {
            reporter.artifact("single.json", report);
        }
    }

    /**
     * Runs optional class-only preparation inside recording and before fleet
     * creation. Ordinary startup remains responsible for its own default work.
     */
    private static AccountComparisonTarget openPrepared(BenchmarkEngine engine,
            Map<String, Object> report, Path data) throws Exception {
        report.put("classPreparation", FirstWritePreload.prepare(engine,
                Boolean.getBoolean("benchmark.classPreload")));
        return AccountComparisonCase.open(engine, AccountComparisonTarget.Mode.NORMAL, data);
    }
}

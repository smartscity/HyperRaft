package io.hyperraft.benchmark;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Owns one normal-write diagnostic sample and its bounded measured-phase recording.
 *
 * <p>Warmup has a separate fleet and state. Verification and JFR export must both
 * succeed; a failed or truncated timeline is never accepted as a stage benchmark.
 */
public final class NormalStageCase {
    private NormalStageCase() {}

    public static void main(String[] args) throws Exception {
        if (args.length != 3 || !Boolean.getBoolean("hyperraft.diagnostics")) {
            throw new IllegalArgumentException("<HYPERRAFT|JRAFT> <output> <data>; diagnostics required");
        }
        BenchmarkEngine engine = BenchmarkEngine.parse(args[0]);
        var mode = AccountComparisonTarget.Mode.NORMAL;
        var reporter = new BenchmarkReporter(Path.of(args[1]), "normal-stages", Path.of(args[2]), engine,
                Map.ofEntries(
                        Map.entry("measurementVersion", "normal-account-stages-v2"),
                        Map.entry("normalWriteProbes", Boolean.getBoolean("benchmark.normalWriteProbes")),
                        Map.entry("replicationProbes", Boolean.getBoolean("benchmark.replicationProbes")),
                        Map.entry("recordingProfile", "explicit-stage-events-no-async-sampling"),
                        Map.entry("businessStateMachine", "account-transfer-v1"),
                        Map.entry("executionMode", "NORMAL"),
                        Map.entry("clientTransport", "embedded-server-ingress-no-client-rpc"),
                        Map.entry("warmupPolicy", "separate fleet; fresh measured accounts and receipts"),
                        Map.entry("latencyPolicy", "embedded-submit-to-result;success-only;drain-in-TPS"),
                        Map.entry("typedWriteSettings", "one-group;64-inflight;256-admission;30s-timeout"),
                        Map.entry("readMode", "startup-barrier-only")));
        Map<String, Object> report = new LinkedHashMap<>();
        report.put("replicationWindowRequested", Integer.getInteger("benchmark.replication.requests", 1));
        report.put("accountHistory", io.hyperraft.benchmark.account.AccountHistoryPolicy.configured().name());
        report.putAll(Map.of("status", "INVALID", "engine", engine.name(), "mode", "NORMAL",
                "nodes", 3, "groups", 1, "inflight", 64, "batchLimit", 1,
                "warmupSeconds", 5, "measureSeconds", 10));
        try {
            try (var warmup = AccountComparisonCase.open(engine, mode,
                    Files.createDirectories(reporter.dataDirectory().resolve("warmup")))) {
                AccountBenchmark.drive(warmup, 64, Duration.ofSeconds(5), new AtomicLong());
                warmup.verify(Duration.ofSeconds(20));
            }
            try (var measured = AccountComparisonCase.open(engine, mode,
                    Files.createDirectories(reporter.dataDirectory().resolve("measure")))) {
                long before = measured.committedIndex();
                Map<String, Object> result;
                try (var recording = BenchmarkRecording.startStages(reporter.directory().resolve("stages.jfr"))) {
                    result = AccountBenchmark.drive(measured, 64, Duration.ofSeconds(10), new AtomicLong());
                    measured.verify(Duration.ofSeconds(20));
                }
                long successful = ((Number) result.get("successful")).longValue();
                AccountComparisonCase.verifyHistory(measured, mode, successful);
                long entries = measured.committedIndex() - before;
                if (entries != successful) {
                    throw new IllegalStateException("normal entry accounting mismatch");
                }
                report.putAll(result);
                report.put("raftEntries", entries);
                report.put("actualRequestsPerEntry", 1.0);
                report.put("replicaAgreement", "PASS");
                report.put("acknowledgedHistory", "PASS");
                report.put("calculationPlacement", "PASS");
                report.put("calculations", measured.machines().stream().map(machine -> Map.of(
                        "preparedRequests", machine.preparedRequests(),
                        "applyCalculations", machine.commandCalculations())).toList());
                report.put("status", "PASS");
            }
        } finally {
            reporter.artifact("account.json", report);
        }
    }
}

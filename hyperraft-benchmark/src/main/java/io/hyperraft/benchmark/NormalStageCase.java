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
        int fixedRequests = Integer.getInteger("benchmark.stage.requests", 0);
        int inflight = Integer.getInteger("benchmark.stage.inflight", 64);
        if (inflight < 1 || inflight > FixedAccountDriver.MAX_INFLIGHT
                || (fixedRequests == 0 && inflight != 64)) {
            throw new IllegalArgumentException("fixed stage inflight bound");
        }
        if (fixedRequests < 0 || fixedRequests > 8192) {
            throw new IllegalArgumentException("fixed stage request bound");
        }
        BenchmarkEngine engine = BenchmarkEngine.parse(args[0]);
        var mode = AccountComparisonTarget.Mode.NORMAL;
        var reporter = new BenchmarkReporter(Path.of(args[1]), "normal-stages", Path.of(args[2]), engine,
                Map.ofEntries(
                        Map.entry("measurementVersion", fixedRequests == 0
                                ? "normal-account-stages-v2" : "normal-account-fixed-stages-v1"),
                        Map.entry("normalWriteProbes", Boolean.getBoolean("benchmark.normalWriteProbes")),
                        Map.entry("replicationProbes", Boolean.getBoolean("benchmark.replicationProbes")),
                        Map.entry("recordingProfile", "explicit-stage-events-no-async-sampling"),
                        Map.entry("businessStateMachine", "account-transfer-v1"),
                        Map.entry("executionMode", "NORMAL"),
                        Map.entry("clientTransport", "embedded-server-ingress-no-client-rpc"),
                        Map.entry("warmupPolicy", fixedRequests == 0
                                ? "separate fleet; fresh measured accounts and receipts"
                                : "512 fixed requests in separate fleet; fresh measured history"),
                        Map.entry("latencyPolicy", "embedded-submit-to-result;success-only;drain-in-TPS"),
                        Map.entry("typedWriteSettings", "one-group;" + inflight + "-inflight;256-admission;30s-timeout"),
                        Map.entry("readMode", "startup-barrier-only")));
        Map<String, Object> report = new LinkedHashMap<>();
        report.put("fixedRequests", fixedRequests);
        report.put("replicationWindowRequested", BenchmarkReplicationPolicy.configured().requests());
        report.put("accountHistory", io.hyperraft.benchmark.account.AccountHistoryPolicy.configured().name());
        report.putAll(Map.of("status", "INVALID", "engine", engine.name(), "mode", "NORMAL",
                "nodes", 3, "groups", 1, "inflight", inflight, "batchLimit", 1,
                "warmupSeconds", 5, "measureSeconds", 10));
        if (fixedRequests > 0) {
            report.put("warmupSeconds", 0);
            report.put("measureSeconds", 0);
            report.put("warmupRequests", 512);
        }
        try {
            try (var warmup = AccountComparisonCase.open(engine, mode,
                    Files.createDirectories(reporter.dataDirectory().resolve("warmup")))) {
                drive(warmup, fixedRequests == 0 ? 0 : 512, 5, inflight);
                warmup.verify(Duration.ofSeconds(20));
            }
            try (var measured = AccountComparisonCase.open(engine, mode,
                    Files.createDirectories(reporter.dataDirectory().resolve("measure")))) {
                report.put("nativeSettings", measured.nativeSettings());
                long before = measured.committedIndex();
                Map<String, Object> result;
                try (var recording = BenchmarkRecording.startStages(reporter.directory().resolve("stages.jfr"))) {
                    result = drive(measured, fixedRequests, 10, inflight);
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

    /**
     * Drives a fixed request population when requested, retaining every terminal result.
     *
     * <p>The historical timed mode remains available when the request count is zero.
     * Fixed-work diagnostics reject failures or drops before a sample can be compared.
     */
    private static Map<String, Object> drive(AccountComparisonTarget target, int requests, int seconds,
                                             int inflight) {
        if (requests == 0) {
            return AccountBenchmark.drive(target, 64, Duration.ofSeconds(seconds), new AtomicLong());
        }
        var result = new FixedAccountDriver().drive(target, requests, 1, inflight, 0);
        if (!result.valid() || result.rows().stream().anyMatch(row -> !row.outcome().equals("SUCCESS"))) {
            throw new IllegalStateException("incomplete fixed-work diagnostic");
        }
        return Map.of("successful", result.rows().size(), "driver", result.evidence(),
                "elapsedNanos", result.elapsedNanos(), "tps", result.rows().size() * 1e9 / result.elapsedNanos());
    }

}

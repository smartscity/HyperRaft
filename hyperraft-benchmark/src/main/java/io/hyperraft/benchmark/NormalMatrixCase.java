package io.hyperraft.benchmark;

import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Runs one finite normal-write cell with separate fixed-work JVM warmup.
 *
 * <p>The case orchestrates native owners and preserves raw driver rows even when
 * verification fails. Timing ends before replica/history verification and metrics
 * export. A failed issued request makes the sample INVALID, never a short tail.
 */
public final class NormalMatrixCase {
    private NormalMatrixCase() {}

    public static void main(String[] args) throws Exception {
        if (args.length != 11) {
            throw new IllegalArgumentException("engine output data name groups payload inflight requests preload rate appendEntries");
        }
        var engine = BenchmarkEngine.parse(args[0]);
        var scenario = new MatrixScenario(args[3], Integer.parseInt(args[4]), Integer.parseInt(args[5]),
                Integer.parseInt(args[6]), Integer.parseInt(args[7]), Integer.parseInt(args[8]),
                Integer.parseInt(args[9]), Integer.parseInt(args[10]));
        if (Boolean.getBoolean("hyperraft.diagnostics") || Boolean.getBoolean("benchmark.normalWriteProbes")) {
            throw new IllegalArgumentException("canonical matrix must run without stage probes");
        }
        System.setProperty("benchmark.append.entries", Integer.toString(scenario.appendEntries()));
        System.setProperty("benchmark.append.waitNanos", "0");
        MatrixResources.enableAllocation();
        var reporter = new BenchmarkReporter(Path.of(args[1]), "normal-matrix", Path.of(args[2]), engine,
                Map.of("measurementVersion", "normal-fixed-work-v1", "scenario", scenario,
                        "businessStateMachine", "account-transfer-v1",
                        "typedWriteSettings", "shared-2-Apply-stripes;256-pending-per-Group;30s-timeout",
                        "readMode", "startup-barrier-only",
                        "histogramPolicy", "all raw intentions; exact nearest-rank quantiles",
                        "clientTransport", "embedded-server-ingress-no-client-rpc",
                        "latencyPolicy", "all intentions; issue and schedule to committed applied result",
                        "warmupPolicy", "512 fixed requests per Group in separate fleet; fresh measurement history"));
        var report = new LinkedHashMap<String, Object>();
        report.put("status", "INVALID");
        report.put("accountHistory", io.hyperraft.benchmark.account.AccountHistoryPolicy.configured().name());
        report.put("engine", engine.name());
        report.put("scenario", scenario);
        var driver = new FixedAccountDriver();
        try {
            try (var warmup = MatrixAccountFleet.open(engine, reporter.dataDirectory().resolve("warmup"),
                    scenario.groups(), scenario.payload())) {
                var warm = driver.drive(warmup, 512, 1, scenario.inflight(), 0);
                requireValid(warm);
                warmup.verify(Duration.ofSeconds(20));
                warmup.verifyHistory(warm.issuedPerGroup());
                report.put("warmupRequestsPerGroup", 512);
            }
            try (var measured = MatrixAccountFleet.open(engine, reporter.dataDirectory().resolve("measure"),
                    scenario.groups(), scenario.payload())) {
                if (scenario.preload() > 0) {
                    var preload = driver.drive(measured, scenario.preload(), 1, scenario.inflight(), 0);
                    requireValid(preload);
                    measured.verify(Duration.ofSeconds(20));
                    measured.verifyHistory(preload.issuedPerGroup());
                }
                report.put("nativeSettings", measured.nativeSettings());
                report.put("physicalBefore", measured.physicalMetrics());
                var committedBefore = measured.committed();
                var workers = MatrixThreadCpu.capture();
                var before = MatrixResources.capture();
                var result = driver.drive(measured, scenario.requests(), scenario.preload() + 1L,
                        scenario.inflight(), scenario.arrivalRate());
                var after = MatrixResources.capture();
                report.put("workerCpuNanos", workers.delta(MatrixThreadCpu.capture()));
                report.put("driver", result.evidence());
                report.put("resourcesBefore", before);
                report.put("resourcesAfter", after);
                report.put("resourcesDelta", MatrixResources.delta(before, after));
                report.put("physicalAfter", measured.physicalMetrics());
                requireValid(result);
                measured.verify(Duration.ofSeconds(20));
                var counts = new LinkedHashMap<String, Long>();
                result.issuedPerGroup().forEach((group, count) -> counts.put(group, count + scenario.preload()));
                measured.verifyHistory(counts);
                var committedAfter = measured.committed();
                for (var group : measured.groups()) {
                    if (committedAfter.get(group.value()) - committedBefore.get(group.value())
                            != result.issuedPerGroup().get(group.value())) {
                        throw new IllegalStateException("matrix commit index/history mismatch");
                    }
                }
                report.put("committedBefore", committedBefore);
                report.put("committedAfter", committedAfter);
                report.put("verifiedHistoryPerGroup", counts);
                report.put("replicaAgreement", "PASS");
                report.put("acknowledgedHistory", "PASS");
                report.put("calculationPlacement", "PASS");
                report.put("status", result.rows().stream().anyMatch(row -> row.outcome().equals("DRIVER_DROP"))
                        ? "OVERLOADED" : "PASS");
            }
        } catch (Exception failure) {
            report.put("status", "INVALID");
            report.put("failure", failure.toString());
            throw failure;
        } finally {
            reporter.artifact("matrix.json", report);
            System.out.println("Normal matrix evidence: " + reporter.directory());
        }
    }

    private static void requireValid(FixedAccountDriver.ResultSet result) {
        if (!result.valid()) {
            throw new IllegalStateException("failed or incomplete issued matrix request");
        }
    }
}

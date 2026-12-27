package io.hyperraft.benchmark;

import io.hyperraft.benchmark.account.AccountHistoryPolicy;

import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Runs one participant of the separate-JVM normal account comparison.
 *
 * <p>All children validate committed history. Only the driver times requests.
 * The parent checks every exit and receipt before accepting the whole cell.
 */
final class NormalProcessCase {
    static final int PRELOAD = 512;
    static final int DEPTH = 64;

    /**
     * Expects a new parent-owned directory shared only by this experiment.
     */
    public static void main(String[] args) throws Exception {
        if (args.length != 7) {
            throw new IllegalArgumentException("engine directory voter requests port1 port2 port3");
        }
        var engine = BenchmarkEngine.parse(args[0]);
        var root = Path.of(args[1]).toAbsolutePath();
        var voter = Integer.parseInt(args[2]);
        var topology = new ProcessTopology(voter, Arrays.stream(args, 4, 7).map(Integer::parseInt).toList());
        var load = new MatrixScenario("three-process", 1, 29, DEPTH, Integer.parseInt(args[3]), PRELOAD, 0, 32);
        if (AccountHistoryPolicy.configured() != AccountHistoryPolicy.SHARED
                || !BenchmarkReplicationPolicy.configured().equals(new BenchmarkReplicationPolicy(
                        BenchmarkReplicationPolicy.Alignment.EFFECTIVE_V1, 2, 32, true))) {
            throw new IllegalArgumentException("expected shared history and aligned replication");
        }
        MatrixResources.enableAllocation();
        Path data = Files.createDirectory(root.resolve("data-" + voter));
        var phase = new ProcessPhase(root, voter, System.nanoTime() + Duration.ofSeconds(105).toNanos());
        Map<String, Object> report = new LinkedHashMap<>();
        report.put("scenario", load);
        report.put("engine", engine.name());
        report.put("voter", voter);
        report.put("ports", topology.ports());
        report.put("pid", ProcessHandle.current().pid());
        report.put("jdk", Runtime.version().toString());
        report.put("arguments", ManagementFactory.getRuntimeMXBean().getInputArguments());
        try (ProcessVoter replica = engine == BenchmarkEngine.HYPERRAFT
                ? new HyperRaftProcessVoter(data, topology, load.payload())
                : new JraftProcessVoter(data, topology, load.payload())) {
            report.put("settings", replica.settings());
            run(replica, phase, load, report);
        }
        Files.writeString(root.resolve("voter-" + voter + ".json"), BenchmarkReporter.json(report) + "\n");
    }

    /**
     * Uses one leader epoch. Every voter checks the same prefix before and
     * after the finite driver loop. File coordination stays outside that loop.
     */
    private static void run(ProcessVoter voter, ProcessPhase phase, MatrixScenario scenario,
                            Map<String, Object> report) throws Exception {
        phase.join("started");
        boolean driver = phase.claimDriver(voter);
        long term = voter.leaderTerm();
        var load = new FixedAccountDriver();
        if (driver) {
            requireTerm(voter, term);
            voter.verify(Duration.ofSeconds(20));
            voter.openLane();
            long first = voter.committed();
            var warm = load.drive(voter, PRELOAD, 1, DEPTH, 0);
            report.put("preload", warm.evidence());
            if (!warm.valid() || voter.committed() != first + PRELOAD) {
                throw new IllegalStateException("invalid warmup prefix");
            }
        }
        long base = phase.publishIndex("prefix", driver, voter.committed());
        voter.confirm(phase.local(), PRELOAD, base, phase.deadline());
        phase.join("verified");
        report.put("driverTerm", term);
        report.put("base", base);
        var before = MatrixResources.capture();
        phase.join("armed");
        FixedAccountDriver.ResultSet result = null;
        if (driver) {
            requireTerm(voter, term);
            result = load.drive(voter, scenario.requests(), PRELOAD + 1, DEPTH, 0);
            requireTerm(voter, term);
        }
        long end = phase.publishIndex("finish", driver, voter.committed());
        var after = MatrixResources.capture();
        report.put("resourcesBefore", before);
        report.put("resourcesAfter", after);
        report.put("resourcesDelta", MatrixResources.delta(before, after));
        if (end != base + scenario.requests()) {
            throw new IllegalStateException("unexpected commit progress");
        }
        if (driver) {
            if (!result.valid()) {
                throw new IllegalStateException("unverified transfer");
            }
            report.put("driver", result.evidence());
        }
        voter.confirm(phase.local(), PRELOAD + scenario.requests(), end, phase.deadline());
        report.put("end", end);
        report.put("history", PRELOAD + scenario.requests());
        phase.join("checked");
        if (driver) {
            requireTerm(voter, term);
        }
    }

    private static void requireTerm(ProcessVoter voter, long term) {
        if (term <= 0 || voter.leaderTerm() != term) {
            throw new IllegalStateException("driver lost its original term");
        }
    }
}

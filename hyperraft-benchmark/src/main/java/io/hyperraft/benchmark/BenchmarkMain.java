package io.hyperraft.benchmark;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Gradle entry point; full runs are intentionally opt-in.
 */
public final class BenchmarkMain {
    private BenchmarkMain() { }

    public static void main(String[] args) throws Exception {
        String mode = args.length == 0 ? "quick" : args[0];
        if (mode.equals("server")) {
            if (args.length != 2) {
                throw new IllegalArgumentException("server <deployment.properties>");
            }
            BenchmarkServerProcess.run(Path.of(args[1]));
            return;
        }
        if (mode.equals("client")) {
            if (args.length != 4) {
                throw new IllegalArgumentException("client <deployment.properties> <case.properties> <output>");
            }
            BenchmarkClientProcess.run(Path.of(args[1]), Path.of(args[2]), Path.of(args[3]));
            return;
        }
        if (mode.equals("environment")) {
            if (args.length != 3) {
                throw new IllegalArgumentException("environment <output> <data-directory>");
            }
            new BenchmarkReporter(Path.of(args[1]), "environment", Path.of(args[2]));
            return;
        }
        if (mode.equals("case")) {
            if (args.length != 4) {
                throw new IllegalArgumentException("case <properties> <output> <data-directory>");
            }
            BenchmarkCase invocation = BenchmarkCase.read(Path.of(args[1]));
            BenchmarkReporter reporter = new BenchmarkReporter(Path.of(args[2]), "case",
                    Path.of(args[3]));
            BenchmarkResult result = BenchmarkExecution.run(
                    new BenchmarkRunner(Duration.ofSeconds(45)), reporter,
                    invocation.scenario(), invocation.iteration());
            if (!result.valid() && !expectedOverload(result)) {
                throw new IllegalStateException("invalid iteration; see " + reporter.directory());
            }
            return;
        }
        if (!mode.equals("quick") && !mode.equals("baseline")
                && !mode.equals("probe100") && !mode.equals("probe512")) {
            throw new IllegalArgumentException("use quick, baseline, probe100, or probe512");
        }
        boolean formal = mode.equals("baseline");
        BenchmarkReporter reporter = new BenchmarkReporter(Path.of("benchmark-results"), mode);
        System.out.println("Benchmark report: " + reporter.directory().toAbsolutePath());
        BenchmarkRunner runner = new BenchmarkRunner(Duration.ofSeconds(45));
        List<BenchmarkResult> results = new ArrayList<>();
        if (mode.equals("probe512")) {
            execute(runner, reporter, results, scenario("throughput-i512", 3, 1, 32,
                    8, 512, BenchmarkScenario.Mode.CLOSED, 0, 0, 2,
                    Duration.ofSeconds(30), Duration.ofSeconds(120), 1));
        } else if (mode.equals("probe100")) {
            execute(runner, reporter, results, scenario("groups-100-probe", 3, 100, 32,
                    8, 32, BenchmarkScenario.Mode.CLOSED, 0, 0, 2,
                    Duration.ofSeconds(30), Duration.ofSeconds(120), 1));
        } else if (!formal) {
            execute(runner, reporter, results, scenario("quick", 3, 1, 32,
                    4, 8, BenchmarkScenario.Mode.CLOSED, 0, 0, 2,
                    Duration.ofSeconds(10), Duration.ofSeconds(20), 1));
        } else {
            Duration warmup = Duration.ofSeconds(30);
            Duration measure = Duration.ofSeconds(120);
            execute(runner, reporter, results, scenario("latency", 3, 1, 32,
                    1, 1, BenchmarkScenario.Mode.CLOSED, 0, 0, 2,
                    warmup, measure, 3));
            int cap = Math.min(64, Runtime.getRuntime().availableProcessors() * 2);
            for (int clients : new int[] {1, 2, 4, 8, 16, 32, 64}) {
                if (clients <= cap) execute(runner, reporter, results,
                        scenario("throughput-c" + clients, 3, 1, 32,
                                clients, 32, BenchmarkScenario.Mode.CLOSED, 0, 0, 2,
                                warmup, measure, 3));
            }
            int clients = Math.min(8, cap);
            for (int inflight : new int[] {1, 8, 32, 128, 512}) {
                execute(runner, reporter, results,
                        scenario("throughput-i" + inflight, 3, 1, 32,
                                clients, inflight, BenchmarkScenario.Mode.CLOSED, 0, 0, 2,
                                warmup, measure, 3));
            }
            for (int payload : new int[] {32, 128, 512, 1024, 4096, 16384}) {
                execute(runner, reporter, results,
                        scenario("payload-" + payload, 3, 1, payload,
                                clients, 32, BenchmarkScenario.Mode.CLOSED, 0, 0, 2,
                                warmup, measure, 3));
            }
            for (int groups : new int[] {1, 10, 100}) {
                execute(runner, reporter, results,
                        scenario("groups-" + groups, 3, groups, 32,
                                clients, 32, BenchmarkScenario.Mode.CLOSED, 0, 0, 2,
                                warmup, measure, 3));
            }
            execute(runner, reporter, results,
                    scenario("hot-group", 3, 100, 32, clients, 32,
                            BenchmarkScenario.Mode.CLOSED, 0, 80, 2,
                            warmup, measure, 3));
            execute(runner, reporter, results,
                    scenario("three-node-comparison", 3, 1, 32, clients, 32,
                            BenchmarkScenario.Mode.CLOSED, 0, 0, 2,
                            warmup, measure, 3));
            execute(runner, reporter, results,
                    scenario("five-node-comparison", 5, 1, 32, clients, 32,
                            BenchmarkScenario.Mode.CLOSED, 0, 0, 2,
                            warmup, measure, 3));
            execute(runner, reporter, results,
                    scenario("apply-fairness", 3, 2, 32, clients, 32,
                            BenchmarkScenario.Mode.CLOSED, 0, 90, 1,
                            warmup, measure, 3));
            double closedStable = stableMedianTps(results, "throughput");
            if (closedStable < 1) throw new IllegalStateException("no valid capacity seed");
            for (double factor : new double[] {.25, .5, .75, 1, 1.25, 1.5, 1.75, 2}) {
                long target = Math.max(1, Math.round(closedStable * factor));
                execute(runner, reporter, results,
                        scenario("capacity-" + Math.round(factor * 100), 3, 1, 32,
                                clients, 512, BenchmarkScenario.Mode.OPEN, target, 0, 2,
                                warmup, measure, 3));
            }
            double sustainable = stableMedianTps(results, "capacity");
            if (sustainable < 1) sustainable = closedStable;
            long soakTarget = Math.max(1, Math.round(sustainable * .65));
            execute(runner, reporter, results,
                    scenario("soak-30min", 3, 10, 32, clients, 512,
                            BenchmarkScenario.Mode.OPEN, soakTarget, 0, 2,
                            warmup, Duration.ofMinutes(30), 1));
        }
        reporter.finish(formal);
        if (results.stream().anyMatch(result -> !result.valid()
                && !expectedOverload(result))) {
            throw new IllegalStateException("unexpected invalid iterations; see "
                    + reporter.directory());
        }
    }

    private static BenchmarkScenario scenario(String name, int nodes, int groups,
                                               int bytes, int clients, int inflight,
                                               BenchmarkScenario.Mode mode, long target,
                                               int hot, int stripes, Duration warmup,
                                               Duration measure, int iterations) {
        return new BenchmarkScenario(name, nodes, groups, bytes, clients, inflight,
                mode, target, hot, stripes, warmup, measure, iterations);
    }

    static double stableMedianTps(List<BenchmarkResult> results, String prefix) {
        Map<String, List<BenchmarkResult>> grouped = results.stream()
                .filter(result -> result.scenario().name().startsWith(prefix))
                .collect(Collectors.groupingBy(result -> result.scenario().name()));
        return grouped.values().stream().filter(values -> values.size() >= 3)
                .filter(values -> values.stream().allMatch(BenchmarkMain::stable))
                .map(values -> values.stream()
                        .sorted(Comparator.comparingDouble(BenchmarkResult::successfulTps))
                        .toList().get(values.size() / 2).successfulTps())
                .mapToDouble(Double::doubleValue).max().orElse(0);
    }

    static boolean stable(BenchmarkResult result) {
        return result.valid() && result.failed() == 0 && result.backpressured() == 0
                && result.maxPendingWrites() < 256
                && result.secondHalfP99Nanos() <= Math.max(1,
                        result.firstHalfP99Nanos()) * 1.5
                && result.secondHalfPendingMax() <= result.firstHalfPendingMax() + 8
                && result.secondHalfApplyBacklogMax()
                        <= result.firstHalfApplyBacklogMax() + 8;
    }

    static boolean expectedOverload(BenchmarkResult result) {
        boolean probe = result.scenario().name().equals("throughput-i512")
                || result.scenario().name().startsWith("capacity-");
        String reason = result.invalidReason();
        return probe && result.submitted() > 0 && result.otherFailures() == 0
                && (result.backpressured() > 0 || result.unknownOutcomes() > 0)
                && ("backpressure under overload".equals(reason)
                || "ambiguous outcomes under overload".equals(reason));
    }

    private static void execute(BenchmarkRunner runner, BenchmarkReporter reporter,
                                List<BenchmarkResult> results,
                                BenchmarkScenario scenario) throws IOException {
        for (int iteration = 1; iteration <= scenario.iterations(); iteration++) {
            results.add(BenchmarkExecution.run(runner, reporter, scenario, iteration));
        }
    }
}

package io.hyperraft.benchmark;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Owns one isolated iteration's data directory and cluster lifecycle.
 *
 * <p>Failures become raw invalid results, never empty successful reports.
 * The Cluster closes servers and its MediaDriver before removing its data.
 */
final class BenchmarkExecution {
    private BenchmarkExecution() {
    }

    static BenchmarkResult run(BenchmarkRunner runner, BenchmarkReporter reporter,
                               BenchmarkScenario scenario, int iteration) throws IOException {
        return run(runner, reporter, scenario, iteration, root -> new BenchmarkCluster(
                root, scenario.nodes(), scenario.groups(), scenario.stripes()));
    }

    /**
     * Runs the same workload against an iteration-owned native adapter.
     */
    static BenchmarkResult run(BenchmarkRunner runner, BenchmarkReporter reporter,
                               BenchmarkScenario scenario, int iteration,
                               java.util.function.Function<Path, BenchmarkTarget> factory)
            throws IOException {
        Path root = Files.createTempDirectory(reporter.dataDirectory(), "iteration-");
        BenchmarkResult result;
        try (BenchmarkTarget cluster = factory.apply(root)) {
            result = runner.run(cluster, scenario, iteration, reporter.directory().resolve(
                    scenario.name().replaceAll("[^A-Za-z0-9_-]", "_") + "-" + iteration + ".jfr"));
            for (var diagnostic : cluster.diagnostics().entrySet()) {
                String filename = scenario.name().replaceAll("[^A-Za-z0-9_-]", "_")
                        + "-" + iteration + "-" + diagnostic.getKey();
                Files.writeString(reporter.directory().resolve(filename), diagnostic.getValue());
            }
        } catch (Exception failure) {
            result = BenchmarkResult.invalid(scenario, iteration, describe(failure));
        }
        reporter.add(result);
        System.out.println(scenario.name() + " iteration " + iteration
                + ": " + (result.valid() ? "PASS" : "INVALID " + result.invalidReason())
                + " TPS=" + result.successfulTps()
                + " P99us=" + result.p99Nanos() / 1000);
        return result;
    }

    private static String describe(Throwable failure) {
        StringBuilder message = new StringBuilder();
        for (int depth = 0; failure != null && depth < 8;
             failure = failure.getCause(), depth++) {
            if (depth > 0) {
                message.append(" -> ");
            }
            message.append(failure.getClass().getSimpleName())
                    .append(": ").append(failure.getMessage());
        }
        return message.toString();
    }
}

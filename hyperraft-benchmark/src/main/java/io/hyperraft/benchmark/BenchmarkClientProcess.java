package io.hyperraft.benchmark;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

/**
 * Runs the existing workload engine in a JVM containing no HyperRaftServer.
 *
 * <p>Lifecycle of remote servers belongs to the external launcher. Even failed
 * iterations retain the normal raw result and the available phase journal.
 */
final class BenchmarkClientProcess {
    private BenchmarkClientProcess() {
    }

    static void run(Path configuration, Path caseFile, Path output) throws Exception {
        BenchmarkDeployment deployment = BenchmarkDeployment.read(configuration);
        BenchmarkCase invocation = BenchmarkCase.read(caseFile);
        BenchmarkScenario scenario = invocation.scenario();
        if (deployment.nodeIndex() != 0 || scenario.nodes() != deployment.servers().size()
                || scenario.groups() != deployment.groups() || scenario.stripes() != deployment.stripes()) {
            throw new IllegalArgumentException("case and deployment do not match");
        }
        Files.createDirectories(deployment.root());
        Path data = Files.createDirectory(deployment.root().resolve("data"));
        BenchmarkReporter reporter = new BenchmarkReporter(output, "process", data,
                deployment.measurementMetadata("client"));
        BenchmarkResult result;
        try (var target = new RemoteBenchmarkTarget(deployment,
                reporter.directory().resolve("observations.jsonl"))) {
            result = new BenchmarkRunner(Duration.ofSeconds(45))
                    .run(target, scenario, invocation.iteration());
        } catch (Exception failure) {
            result = BenchmarkResult.invalid(scenario, invocation.iteration(),
                    BenchmarkExecution.describe(failure));
        }
        reporter.add(result);
        if (!result.valid()) {
            throw new IllegalStateException("invalid process iteration: " + result.invalidReason());
        }
    }
}

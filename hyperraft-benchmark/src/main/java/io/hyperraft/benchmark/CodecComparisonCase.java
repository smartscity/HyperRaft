package io.hyperraft.benchmark;

import io.hyperraft.benchmark.codec.CounterEncoding;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;

/**
 * Runs one bounded native Aeron write case using the shared workload and reporter.
 *
 * <p>The fixed input is delta=1 plus 20 padding bytes (28 business bytes).
 * Scenario payloadBytes=32 retains the shared runner's legacy Counter input
 * convention; actual encoded request/result sizes are recorded separately.
 */
public final class CodecComparisonCase {
    private CodecComparisonCase() {
    }

    /**
     * Accepts an encoding and isolated output/data roots; timed settings are fixed.
     */
    public static void main(String[] args) throws Exception {
        if (args.length != 3) {
            throw new IllegalArgumentException("<RECORD|SBE> <output> <data-root>");
        }
        CounterEncoding encoding = CounterEncoding.valueOf(args[0]);
        var codec = encoding.create();
        var command = new CounterCodec().command(32);
        var scenario = new BenchmarkScenario("codec-" + encoding.name().toLowerCase(
                java.util.Locale.ROOT), 3, 1, 32, 4, 8, BenchmarkScenario.Mode.CLOSED,
                0, 0, 2, Duration.ofSeconds(5), Duration.ofSeconds(15), 1);
        var reporter = new BenchmarkReporter(Path.of(args[1]), "codec", Path.of(args[2]),
                BenchmarkEngine.HYPERRAFT, Map.of(
                        "measurementVersion", "counter-record-sbe-v1",
                        "businessCodec", encoding.name(),
                        "businessPayloadBytes", 28,
                        "paddingBytes", 20,
                        "encodedRequestBytes", codec.encode(command).length,
                        "encodedResultBytes", codec.encodeResult(command, 1L).length,
                        "sbeGeneratorVersion", "1.39.0",
                        "comparison", "fixed-Aeron;equal-business-input;wire-sizes-may-differ"));
        BenchmarkResult result = BenchmarkExecution.run(new BenchmarkRunner(Duration.ofSeconds(30)),
                reporter, scenario, 1,
                root -> new BenchmarkCluster(root, 3, 1, 2, codec));
        if (!result.valid() || result.failed() != 0 || result.backpressured() != 0) {
            throw new IllegalStateException("invalid codec comparison; retain " + reporter.directory());
        }
    }
}

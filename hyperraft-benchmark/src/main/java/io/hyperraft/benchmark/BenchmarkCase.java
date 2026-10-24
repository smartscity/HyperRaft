package io.hyperraft.benchmark;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Properties;
import java.util.Set;

/**
 * Adapts one persisted CI case to the existing workload contract.
 *
 * <p>Configuration is immutable after parsing. Unknown properties fail before
 * starting any servers; an iteration retains its original repetition number.
 */
record BenchmarkCase(BenchmarkScenario scenario, int iteration) {
    private static final Set<String> KEYS = Set.of("name", "nodes", "groups",
            "payloadBytes", "clients", "inflight", "mode", "targetTps",
            "hotPercent", "stripes", "warmupSeconds", "measureSeconds",
            "iterations", "iteration");

    static BenchmarkCase read(Path path) throws IOException {
        Properties properties = new Properties();
        try (var input = Files.newBufferedReader(path)) {
            properties.load(input);
        }
        if (!properties.stringPropertyNames().equals(KEYS)) {
            throw new IllegalArgumentException("case must contain exactly " + KEYS);
        }
        BenchmarkScenario scenario = new BenchmarkScenario(properties.getProperty("name"),
                number(properties, "nodes"), number(properties, "groups"),
                number(properties, "payloadBytes"), number(properties, "clients"),
                number(properties, "inflight"), BenchmarkScenario.Mode.valueOf(
                        properties.getProperty("mode")),
                Long.parseLong(properties.getProperty("targetTps")),
                number(properties, "hotPercent"), number(properties, "stripes"),
                Duration.ofSeconds(number(properties, "warmupSeconds")),
                Duration.ofSeconds(number(properties, "measureSeconds")),
                number(properties, "iterations"));
        int iteration = number(properties, "iteration");
        if (iteration < 1 || iteration > scenario.iterations()) {
            throw new IllegalArgumentException("iteration outside planned repetitions");
        }
        return new BenchmarkCase(scenario, iteration);
    }

    private static int number(Properties properties, String key) {
        return Integer.parseInt(properties.getProperty(key));
    }
}

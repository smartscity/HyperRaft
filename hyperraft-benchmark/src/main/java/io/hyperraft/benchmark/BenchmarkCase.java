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
        validateBudget(scenario);
        int iteration = number(properties, "iteration");
        if (iteration < 1 || iteration > scenario.iterations()) {
            throw new IllegalArgumentException("iteration outside planned repetitions");
        }
        return new BenchmarkCase(scenario, iteration);
    }

    /**
     * Applies the Phase 1 resource budget before the CLI can create servers.
     *
     * <p>The Python planner enforces the same public case contract. Direct
     * invocation of a Properties file must not bypass those admission bounds.
     */
    private static void validateBudget(BenchmarkScenario scenario) {
        if (scenario.name().length() > 80 || scenario.groups() > 100
                || scenario.payloadBytes() > 16384 || scenario.clients() > 64
                || scenario.inflight() > 512 || scenario.stripes() > 16
                || scenario.iterations() > 10 || scenario.targetTps() < 0
                || scenario.targetTps() > 1_000_000
                || scenario.warmup().compareTo(Duration.ofSeconds(600)) > 0
                || scenario.measure().compareTo(Duration.ofSeconds(7200)) > 0
                || scenario.measure().toSeconds() * scenario.targetTps() > 1_000_000_000L) {
            throw new IllegalArgumentException("case exceeds Phase 1 resource budget");
        }
    }

    private static int number(Properties properties, String key) {
        return Integer.parseInt(properties.getProperty(key));
    }
}

package io.hyperraft.benchmark;

import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;

/**
 * Benchmark-only adapter selection and explicit native measurement contracts.
 */
enum BenchmarkEngine {
    HYPERRAFT {
        @Override
        BenchmarkTarget open(Path root, BenchmarkScenario scenario) {
            return new BenchmarkCluster(root, scenario.nodes(), scenario.groups(), scenario.stripes());
        }

        @Override
        Map<String, Object> metadata() {
            return Map.of("engine", "hyperraft", "engineVersion", "source-commit",
                    "clientTransport", "native-aeron-udp");
        }
    },
    JRAFT {
        @Override
        BenchmarkTarget open(Path root, BenchmarkScenario scenario) {
            return new JraftBenchmarkCluster(root, scenario);
        }

        @Override
        Map<String, Object> metadata() {
            return Map.ofEntries(
                    Map.entry("engine", "jraft"),
                    Map.entry("engineVersion", "1.4.1"),
                    Map.entry("clientTransport", "native-bolt-tcp"),
                    Map.entry("topology", "same-jvm-loopback-tcp"),
                    Map.entry("aeronVersion", "NOT_APPLICABLE"),
                    Map.entry("storageSyncMode", "rocksdb-sync-log-and-sync-meta"),
                    Map.entry("segmentBytes", "NOT_APPLICABLE"),
                    Map.entry("typedWriteSettings", "native-fsm;disruptor=1024;timeout=30s;group-envelope-v1;shared-node-listener;global-inflight"),
                    Map.entry("electionTimeoutPolicy", "native-jraft-electionTimeoutMs=3000"));
        }
    };

    /**
     * Creates an iteration-owned adapter with independent native storage.
     */
    abstract BenchmarkTarget open(Path root, BenchmarkScenario scenario);

    /**
     * Identifies native differences without changing shared measurement semantics.
     */
    abstract Map<String, Object> metadata();

    static BenchmarkEngine parse(String value) {
        return valueOf(value.toUpperCase(Locale.ROOT));
    }
}

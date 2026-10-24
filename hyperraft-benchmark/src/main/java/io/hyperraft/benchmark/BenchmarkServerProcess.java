package io.hyperraft.benchmark;

import io.aeron.driver.MediaDriver;
import io.aeron.driver.ThreadingMode;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.state.StateMachine;
import io.hyperraft.runtime.config.ElectionConfig;
import io.hyperraft.server.HyperRaftServer;
import io.hyperraft.server.config.ServerConfig;
import io.hyperraft.server.config.TypedWriteSettings;
import io.hyperraft.storage.config.StorageConfig;
import io.hyperraft.transport.aeron.config.AeronTransportConfig;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Assembles exactly one real Server and its own Aeron MediaDriver per JVM.
 *
 * <p>The main thread owns startup, a bounded lifetime, run-local stop-file
 * polling, final evidence, and orderly close. Storage is retained for review;
 * the launcher owns eventual cleanup. Existing data is never reused silently.
 */
final class BenchmarkServerProcess {
    private BenchmarkServerProcess() {
    }

    static void run(Path configuration) throws Exception {
        BenchmarkDeployment deployment = BenchmarkDeployment.read(configuration);
        if (deployment.nodeIndex() < 1) {
            throw new IllegalArgumentException("server requires nodeIndex > 0");
        }
        Path root = deployment.root();
        Files.createDirectories(root);
        Path data = Files.createDirectory(root.resolve("data"));
        String directory = root.resolve("aeron").toString();
        var environment = BenchmarkEnvironment.capture(data);
        environment.putAll(deployment.measurementMetadata("server"));
        BenchmarkReporter.write(root.resolve("environment.json"), environment);
        Map<GroupId, CounterWorkload> counters = new LinkedHashMap<>();
        deployment.groupIds().forEach(group -> counters.put(group, new CounterWorkload()));
        Map<GroupId, StateMachine> machines = new LinkedHashMap<>(counters);
        var local = deployment.servers().get(deployment.nodeIndex() - 1);
        ServerConfig config = new ServerConfig(deployment.clusterId(), local.node(),
                deployment.memberships(), deployment.discovery(),
                new ElectionConfig(Duration.ofSeconds(deployment.groups() >= 100 ? 30 : 3),
                        Duration.ofSeconds(deployment.groups() >= 100 ? 60 : 6), Duration.ofMillis(100)),
                new AeronTransportConfig(directory, 2001, 2048, 2000, false), new StorageConfig(data));
        try (MediaDriver driver = MediaDriver.launchEmbedded(new MediaDriver.Context()
                .aeronDirectoryName(directory).threadingMode(ThreadingMode.SHARED)
                .dirDeleteOnShutdown(true));
             HyperRaftServer server = HyperRaftServer.createTyped(config, machines,
                     new CounterCodec(), new TypedWriteSettings(deployment.stripes(), 64,
                             256, Duration.ofSeconds(30)))) {
            server.start();
            try (var diagnostics = new BenchmarkDiagnostics(deployment, server, counters)) {
                BenchmarkReporter.writeAtomically(root.resolve("ready.json"), Map.of(
                        "runId", deployment.runId(), "pid", ProcessHandle.current().pid(),
                        "node", local.node().nodeId().value(), "udpEndpoint", local.node().endpoint(),
                        "diagnosticsPort", local.controlPort(), "startedAt", Instant.now().toString()));
                long deadline = System.nanoTime() + Duration.ofSeconds(deployment.lifetimeSeconds()).toNanos();
                while (!Files.exists(root.resolve("stop")) && System.nanoTime() < deadline) {
                    Thread.sleep(100);
                }
                BenchmarkReporter.write(root.resolve("final-replicas.json"), counters.entrySet().stream()
                        .map(entry -> ReplicaSample.capture(server, entry.getKey(), entry.getValue().value())).toList());
            }
        }
        BenchmarkReporter.write(root.resolve("stopped.json"), Map.of("runId", deployment.runId(),
                "pid", ProcessHandle.current().pid(), "closedAt", Instant.now().toString()));
    }
}

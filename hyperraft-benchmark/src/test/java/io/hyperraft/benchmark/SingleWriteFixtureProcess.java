package io.hyperraft.benchmark;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/**
 * Owns one bounded, fresh-JVM native first-write fixture and its process log.
 *
 * <p>Each invocation starts the ordinary case entry without loading business
 * classes in advance. The child inherits only explicit benchmark properties and
 * required VM/agent arguments. Exit, timeout and interruption all reclaim the
 * child; no subprocess survives a failed test.
 */
final class SingleWriteFixtureProcess {
    private static final List<String> PROPERTIES = List.of(
            "hyperraft.diagnostics", "benchmark.normalWriteProbes", "benchmark.replicationProbes",
            "benchmark.admissionProbes", "benchmark.sendPathProbes", "benchmark.atomicWriteProbes",
            "benchmark.observe", "benchmark.alignJraft", "benchmark.replication.requests",
            "benchmark.replication.windowAlignment",
            "hyperraft.benchmark.accountHistory", "jraft.signal.node.describe.dir",
            "jraft.signal.node.metrics.dir", "jraft.signal.thread.pool.metrics.dir");

    record Result(long processId, Path directory) {
    }

    private SingleWriteFixtureProcess() {
    }

    /**
     * Runs exactly one business write, retaining the original case artifacts.
     */
    static Result run(BenchmarkEngine engine, boolean preload, Path output, Path data) throws Exception {
        Files.createDirectories(output);
        Set<Path> before;
        try (var files = Files.list(output)) {
            before = files.filter(Files::isDirectory).collect(Collectors.toSet());
        }
        String classpath = System.getProperty("hyperraft.test.classpath");
        if (classpath == null || classpath.isBlank()) {
            throw new IllegalStateException("singleWriteTest must supply the complete test runtime classpath");
        }
        var command = new ArrayList<String>();
        command.add(Path.of(System.getProperty("java.home"), "bin", "java").toString());
        ManagementFactory.getRuntimeMXBean().getInputArguments().stream()
                .filter(argument -> argument.startsWith("-javaagent:") || argument.startsWith("--add-exports=")
                        || argument.startsWith("--add-opens=") || argument.startsWith("-Xms")
                        || argument.startsWith("-Xmx"))
                .forEach(command::add);
        assertTrue(command.stream().anyMatch(argument -> argument.startsWith("-javaagent:")),
                "native fixture requires the same configured observation agent");
        for (String property : PROPERTIES) {
            String value = System.getProperty(property);
            if (value != null) {
                command.add("-D" + property + "=" + value);
            }
        }
        command.add("-Dbenchmark.classPreload=" + preload);
        command.addAll(List.of("-cp", classpath, NormalSingleWriteCase.class.getName(),
                engine.name(), output.toAbsolutePath().toString(), data.toAbsolutePath().toString()));
        Path log = output.resolve("fixture-process.log");
        Process child = new ProcessBuilder(command).redirectErrorStream(true)
                .redirectOutput(log.toFile()).start();
        try {
            assertTrue(child.waitFor(75, TimeUnit.SECONDS), () -> "native fixture timed out; see " + log);
            assertEquals(0, child.exitValue(), () -> "native fixture failed; see " + log);
            assertTrue(child.pid() != ProcessHandle.current().pid(), "fixture must use a fresh JVM");
            try (var files = Files.list(output)) {
                List<Path> created = files.filter(Files::isDirectory).filter(path -> !before.contains(path)).toList();
                assertEquals(1, created.size(), "one child invocation must produce one fresh case directory");
                return new Result(child.pid(), created.getFirst());
            }
        } finally {
            if (child.isAlive()) {
                child.destroyForcibly();
                assertTrue(child.waitFor(10, TimeUnit.SECONDS), "failed to reclaim native fixture child");
            }
        }
    }
}

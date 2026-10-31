package io.hyperraft.benchmark;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.storage.log.FileLogStorage;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Separates reopened-cache first reads from repeated reads of identical log bytes.
 *
 * <p>This storage-only probe does not evict the OS page cache and cannot measure
 * consensus throughput. Both runtimes receive the same explicit read probe; no
 * asynchronous JVM sampler or native signal handler is used.
 */
public final class StorageReadMatrixCase {
    record Read(String phase, long index, long startNanos, long endNanos) {}

    private StorageReadMatrixCase() {}

    public static void main(String[] args) throws Exception {
        if (args.length != 2 || !Boolean.getBoolean("hyperraft.diagnostics")
                || !Boolean.getBoolean("benchmark.normalWriteProbes")) {
            throw new IllegalArgumentException("output data; explicit read diagnostics required");
        }
        var reporter = new BenchmarkReporter(Path.of(args[0]), "storage-read-matrix", Path.of(args[1]),
                BenchmarkEngine.HYPERRAFT, Map.of("measurementVersion", "cache-read-v1",
                        "scope", "storage-only; reopened derived cache; OS page cache not evicted"));
        var report = new LinkedHashMap<String, Object>();
        report.put("status", "INVALID");
        var rows = new ArrayList<Read>(8320);
        var entries = new ArrayList<LogEntry>(128);
        for (int i = 1; i <= 128; i++) {
            entries.add(new LogEntry(i, 1, new AccountPayloadCodec(29)
                    .encode(new io.hyperraft.benchmark.account.AccountModel.Request(i, i % 2, 1 - i % 2, 1))));
        }
        try {
            var node = new NodeId("node-1");
            var group = new GroupId("group-1");
            var storage = new FileLogStorage(reporter.dataDirectory(), node, group);
            storage.append(entries);
            storage.commit(128);
            var reopened = new FileLogStorage(reporter.dataDirectory(), node, group);
            try (var recording = BenchmarkRecording.startStages(reporter.directory().resolve("reads.jfr"))) {
                for (int i = 0; i < 8320; i++) {
                    int index = i % 128;
                    long start = System.nanoTime();
                    var value = reopened.entry(index + 1).orElseThrow();
                    long end = System.nanoTime();
                    if (!value.equals(entries.get(index))) {
                        throw new IllegalStateException("reopened read identity mismatch");
                    }
                    rows.add(new Read(i < 128 ? "CACHE_COLD" : "CACHE_WARM", index + 1, start, end));
                }
            }
            report.put("committedIndex", reopened.commitIndex());
            report.put("identityVerification", "PASS");
            report.put("status", "PASS");
        } finally {
            report.put("reads", rows);
            reporter.artifact("storage-reads.json", report);
        }
    }
}

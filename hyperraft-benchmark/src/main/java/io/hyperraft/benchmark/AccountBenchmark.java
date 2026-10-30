package io.hyperraft.benchmark;

import io.hyperraft.benchmark.account.AccountModel;
import io.hyperraft.benchmark.account.AccountWorkload;
import io.hyperraft.core.identity.GroupId;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/**
 * Matched account workload using the existing fleet, histogram and raw reporter.
 *
 * <p>Both modes use the embedded lane ingress, identical business requests and
 * batching. This comparison isolates where calculation occurs, and is separate
 * from Counter's native client RPC benchmark. A failed request invalidates the run.
 */
final class AccountBenchmark {
    private AccountBenchmark() {}

    static void run(String[] args) throws Exception {
        if (args.length != 9) {
            throw new IllegalArgumentException("account <COMMANDS|RESULTS> <output> <data> "
                    + "<groups> <batch-size> <inflight> <warmup-seconds> <measure-seconds>");
        }
        var mode = AccountWorkload.Mode.valueOf(args[1]);
        int groups = Integer.parseInt(args[4]);
        int batch = Integer.parseInt(args[5]);
        int inflight = Integer.parseInt(args[6]);
        int warmup = Integer.parseInt(args[7]);
        int measure = Integer.parseInt(args[8]);
        if (groups < 1 || groups > 16 || batch < 1 || batch > 32 || inflight < 1
                || inflight > 256 || warmup < 0 || warmup > 60 || measure < 1 || measure > 120) {
            throw new IllegalArgumentException("account budget");
        }
        var reporter = new BenchmarkReporter(Path.of(args[2]), "account", Path.of(args[3]),
                BenchmarkEngine.HYPERRAFT, Map.of(
                        "measurementVersion", "account-transfer-v1",
                        "businessStateMachine", "account-transfer-v1",
                        "executionMode", mode.name(),
                        "clientTransport", "embedded-business-lane",
                        "warmupPolicy", "separate warmup fleet; fresh accounts and receipts for measurement",
                        "latencyPolicy", "success-only;embedded-submit-to-result;drain-in-TPS",
                        "readMode", "per-batch ReadIndex and applied-state barrier"));
        Path data = Files.createTempDirectory(reporter.dataDirectory(), "account-");
        var report = new LinkedHashMap<String, Object>();
        report.put("mode", mode.name());
        report.put("groups", groups);
        report.put("batchLimit", batch);
        report.put("inflight", inflight);
        report.put("warmupSeconds", warmup);
        report.put("measureSeconds", measure);
        report.put("ingress", "embedded business lane; real three-node Aeron Raft; majority+leader-apply");
        report.put("workload", "same-group account transfer of one unit; alternating direction; stable unique request ID");
        report.put("status", "INVALID");
        try {
            if (warmup > 0) {
                Path warmupData = Files.createTempDirectory(reporter.dataDirectory(), "account-warmup-");
                try (var cluster = new AccountWorkload(warmupData, groups, mode, batch, 1_000_000_000)) {
                    drive(cluster, inflight, Duration.ofSeconds(warmup), new java.util.concurrent.atomic.AtomicLong());
                    cluster.verify(Duration.ofSeconds(20));
                }
            }
            // Receipt retention makes apply cost state-dependent. Both modes must
            // enter measurement with identical empty receipts, irrespective of
            // how many operations their timed JIT warmup completed.
            try (var cluster = new AccountWorkload(data, groups, mode, batch, 1_000_000_000)) {
                var sequence = new java.util.concurrent.atomic.AtomicLong();
                var before = positions(cluster);
                capture(cluster, reporter.directory(), "before");
                var result = drive(cluster, inflight, Duration.ofSeconds(measure), sequence);
                cluster.verify(Duration.ofSeconds(20));
                var after = positions(cluster);
                capture(cluster, reporter.directory(), "after");
                long entries = 0;
                for (GroupId group : cluster.groups()) {
                    entries += after.get(group) - before.get(group);
                }
                report.putAll(result);
                report.put("raftEntries", entries);
                report.put("actualRequestsPerEntry", ((Number) result.get("successful")).doubleValue() / entries);
                report.put("replicaAgreement", "PASS");
                report.put("calculations", cluster.servers().stream().map(server -> Map.of(
                        "node", server.config().node().nodeId().value(),
                        "preparedRequests", cluster.groups().stream().mapToLong(group -> cluster.machine(
                                server.config().node().nodeId(), group).preparedRequests()).sum(),
                        "applyCalculations", cluster.groups().stream().mapToLong(group -> cluster.machine(
                                server.config().node().nodeId(), group).commandCalculations()).sum())).toList());
                report.put("status", "PASS");
            }
        } catch (Exception failure) {
            report.put("failure", failure.toString());
            throw failure;
        } finally {
            reporter.artifact("account.json", report);
            System.out.println("Account evidence: " + reporter.directory());
        }
    }

    private record Pending(long start, CompletableFuture<AccountModel.Result> future) {}

    static Map<String, Object> drive(io.hyperraft.benchmark.account.AccountLoadTarget cluster, int inflight,
                                             Duration duration,
                                             java.util.concurrent.atomic.AtomicLong sequence) {
        var pending = new ArrayList<Pending>();
        var latency = new LatencyHistogram();
        long start = System.nanoTime();
        long deadline = start + duration.toNanos();
        long submitted = 0;
        while (System.nanoTime() < deadline || !pending.isEmpty()) {
            while (System.nanoTime() < deadline && pending.size() < inflight) {
                long id = sequence.incrementAndGet();
                GroupId group = cluster.groups().get((int) ((id - 1) % cluster.groups().size()));
                int source = (int) ((id / cluster.groups().size()) % 2);
                long admitted = System.nanoTime();
                pending.add(new Pending(admitted, cluster.submit(group,
                        new AccountModel.Request(id, source, 1 - source, 1), Duration.ofSeconds(30))));
                submitted++;
            }
            cluster.poll();
            var iterator = pending.iterator();
            while (iterator.hasNext()) {
                Pending request = iterator.next();
                if (request.future().isDone()) {
                    var result = request.future().getNow(null);
                    if (result.status() != AccountModel.Status.SUCCESS) {
                        throw new IllegalStateException("account business result " + result.status());
                    }
                    long observed = System.nanoTime();
                    io.hyperraft.benchmark.diagnostics.AccountStageTrace.emit("REQUEST", "", result.id(),
                            0, 0, request.start(), observed);
                    latency.record(observed - request.start());
                    iterator.remove();
                }
            }
            if (System.nanoTime() > deadline + Duration.ofSeconds(35).toNanos()) {
                throw new IllegalStateException("account drain timeout");
            }
            java.util.concurrent.locks.LockSupport.parkNanos(100_000);
        }
        long elapsed = System.nanoTime() - start;
        return Map.ofEntries(Map.entry("submitted", submitted), Map.entry("successful", latency.count()),
                Map.entry("errors", 0), Map.entry("elapsedNanos", elapsed),
                Map.entry("requestsPerSecond", latency.count() * 1_000_000_000.0 / elapsed),
                Map.entry("p50Nanos", latency.percentile(50)), Map.entry("p95Nanos", latency.percentile(95)),
                Map.entry("p99Nanos", latency.percentile(99)), Map.entry("p999Nanos", latency.percentile(99.9)),
                Map.entry("histogram", latency.snapshot()));
    }

    private static Map<GroupId, Long> positions(AccountWorkload cluster) {
        var positions = new LinkedHashMap<GroupId, Long>();
        for (GroupId group : cluster.groups()) {
            positions.put(group, cluster.leader(group).view(group).commitIndex());
        }
        return positions;
    }

    private static void capture(AccountWorkload cluster, Path output, String boundary) throws Exception {
        if (!Boolean.getBoolean("benchmark.observe")) {
            return;
        }
        for (var server : cluster.servers()) {
            var connection = new java.net.URI("http://127.0.0.1:" + server.metricsAddress().getPort()
                    + "/metrics").toURL().openConnection();
            connection.setConnectTimeout(2000);
            connection.setReadTimeout(2000);
            try (var input = connection.getInputStream()) {
                Files.write(output.resolve(server.config().node().nodeId().value() + "-" + boundary + ".prom"),
                        input.readAllBytes());
            }
        }
    }
}

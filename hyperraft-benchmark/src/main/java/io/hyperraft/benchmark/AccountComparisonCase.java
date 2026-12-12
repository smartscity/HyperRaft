package io.hyperraft.benchmark;

import io.hyperraft.benchmark.account.AccountModel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Runs one native account case through the existing account load driver.
 *
 * <p>Each measurement starts with fresh account state after a separate warmup
 * fleet. The report counts business requests separately from Raft entries and
 * rejects wrong calculation placement or acknowledged history loss.
 */
public final class AccountComparisonCase {
    private static final long BALANCE = 1_000_000_000;

    private AccountComparisonCase() {}

    public static void main(String[] args) throws Exception {
        if (args.length != 4) {
            throw new IllegalArgumentException("<HYPERRAFT|JRAFT> <NORMAL|PRECOMPUTED> <output> <data>");
        }
        var engine = BenchmarkEngine.parse(args[0]);
        var mode = AccountComparisonTarget.Mode.valueOf(args[1]);
        var reporter = new BenchmarkReporter(Path.of(args[2]), "account-four-way", Path.of(args[3]),
                engine, Map.ofEntries(
                        Map.entry("measurementVersion", "account-four-way-v1"),
                        Map.entry("businessStateMachine", "account-transfer-v1"),
                        Map.entry("executionMode", mode.name()),
                        Map.entry("clientTransport", "embedded-server-ingress-no-client-rpc"),
                        Map.entry("warmupPolicy", "separate fleet; fresh measured accounts and receipts"),
                        Map.entry("latencyPolicy", "embedded-submit-to-result;success-only;drain-in-TPS"),
                        Map.entry("typedWriteSettings", "one-group;64-inflight;256-admission;30s-timeout"),
                        Map.entry("readMode", mode == AccountComparisonTarget.Mode.PRECOMPUTED
                                ? "per-batch ReadIndex and applied-state barrier" : "startup-barrier-only")));
        var report = new LinkedHashMap<String, Object>();
        report.put("status", "INVALID");
        report.put("accountHistory", io.hyperraft.benchmark.account.AccountHistoryPolicy.configured().name());
        report.put("engine", engine.name());
        report.put("mode", mode.name());
        report.put("nodes", 3);
        report.put("groups", 1);
        report.put("inflight", 64);
        report.put("batchLimit", mode == AccountComparisonTarget.Mode.NORMAL ? 1 : 32);
        report.put("warmupSeconds", 5);
        report.put("measureSeconds", 10);
        try {
            try (var warmup = open(engine, mode, Files.createDirectories(reporter.dataDirectory().resolve("warmup")))) {
                AccountBenchmark.drive(warmup, 64, Duration.ofSeconds(5), new AtomicLong());
                warmup.verify(Duration.ofSeconds(20));
            }
            try (var measured = open(engine, mode, Files.createDirectories(reporter.dataDirectory().resolve("measure")))) {
                report.put("nativeSettings", measured.nativeSettings());
                long before = measured.committedIndex();
                var result = AccountBenchmark.drive(measured, 64, Duration.ofSeconds(10), new AtomicLong());
                measured.verify(Duration.ofSeconds(20));
                long successful = ((Number) result.get("successful")).longValue();
                long entries = measured.committedIndex() - before;
                verifyHistory(measured, mode, successful);
                if (entries <= 0 || mode == AccountComparisonTarget.Mode.NORMAL && entries != successful) {
                    throw new IllegalStateException("unexpected business requests per Raft entry");
                }
                report.putAll(result);
                report.put("raftEntries", entries);
                report.put("actualRequestsPerEntry", (double) successful / entries);
                report.put("replicaAgreement", "PASS");
                report.put("acknowledgedHistory", "PASS");
                report.put("calculationPlacement", "PASS");
                report.put("calculations", measured.machines().stream().map(machine -> Map.of(
                        "preparedRequests", machine.preparedRequests(),
                        "applyCalculations", machine.commandCalculations())).toList());
                report.put("status", "PASS");
            }
        } catch (Exception failure) {
            report.put("status", "INVALID");
            report.put("failure", failure.toString());
            throw failure;
        } finally {
            reporter.artifact("account.json", report);
            System.out.println("Account four-way evidence: " + reporter.directory());
        }
    }

    static AccountComparisonTarget open(BenchmarkEngine engine, AccountComparisonTarget.Mode mode, Path root) {
        return engine == BenchmarkEngine.HYPERRAFT
                ? new HyperRaftAccountTarget(root, mode, BALANCE)
                : new JraftAccountTarget(root, mode, BALANCE);
    }

    static void verifyHistory(AccountComparisonTarget target, AccountComparisonTarget.Mode mode, long count) {
        if (count < 1 || count > AccountModel.MAX_RECEIPTS) {
            throw new IllegalStateException("account history outside bounds");
        }
        long prepared = 0;
        for (var machine : target.machines()) {
            var state = machine.snapshot();
            if (state.receipts().size() != count || state.outbox().size() != count
                    || state.accounts().get(0).balance() != BALANCE + count % 2
                    || state.accounts().get(1).balance() != BALANCE - count % 2
                    || state.accounts().get(0).version() != count
                    || state.accounts().get(1).version() != count) {
                throw new IllegalStateException("acknowledged account history mismatch");
            }
            for (long id = 1; id <= count; id++) {
                var fact = state.receipts().get(id);
                int source = (int) (id % 2);
                if (fact == null || !fact.request().equals(new AccountModel.Request(id, source, 1 - source, 1))
                        || fact.result().status() != AccountModel.Status.SUCCESS) {
                    throw new IllegalStateException("missing or different account intent " + id);
                }
            }
            long expectedApply = mode == AccountComparisonTarget.Mode.NORMAL ? count : 0;
            if (machine.commandCalculations() != expectedApply) {
                throw new IllegalStateException("business calculation in wrong stage");
            }
            prepared += machine.preparedRequests();
        }
        if (prepared != (mode == AccountComparisonTarget.Mode.NORMAL ? 0 : count)) {
            throw new IllegalStateException("unexpected precomputed request count");
        }
    }
}

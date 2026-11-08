package io.hyperraft.benchmark;

import static org.junit.jupiter.api.Assertions.*;
import io.hyperraft.benchmark.account.AccountModel;
import io.hyperraft.benchmark.account.AccountModel.Request;
import io.hyperraft.benchmark.account.AccountModel.Result;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.locks.LockSupport;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Actual three-replica correctness, separate from timed performance evidence.
 */
@Timeout(90)
class AccountFourWayTest {
    @ParameterizedTest
    @CsvSource({"HYPERRAFT,NORMAL", "HYPERRAFT,PRECOMPUTED", "JRAFT,NORMAL", "JRAFT,PRECOMPUTED"})
    void nativePathsPreserveOrderedResultsAndComputationLocation(
            BenchmarkEngine engine, AccountComparisonTarget.Mode mode, @TempDir Path root) {
        try (var target = AccountComparisonCase.open(engine, mode, root)) {
            var group = target.groups().getFirst();
            long before = target.committedIndex();
            var results = new ArrayList<CompletableFuture<Result>>();
            for (int id = 1; id <= 64; id++) {
                int source = id % 2;
                results.add(target.submit(group, new Request(id, source, 1 - source, 1), Duration.ofSeconds(20)));
            }
            await(target, results);
            target.verify(Duration.ofSeconds(15));
            AccountComparisonCase.verifyHistory(target, mode, 64);
            long entries = target.committedIndex() - before;
            assertEquals(mode == AccountComparisonTarget.Mode.NORMAL ? 64 : 2, entries);
            for (int i = 0; i < results.size(); i++) {
                assertEquals(i + 1, results.get(i).join().id());
                assertEquals(AccountModel.Status.SUCCESS, results.get(i).join().status());
            }
            var retry = target.submit(group, new Request(1, 1, 0, 1), Duration.ofSeconds(20));
            await(target, List.of(retry));
            assertEquals(results.getFirst().join(), retry.join());
            target.verify(Duration.ofSeconds(15));
            assertEquals(64, target.machines().getFirst().snapshot().receipts().size());

            var first = target.submit(group, new Request(65, 0, -1, 700_000_000), Duration.ofSeconds(20));
            var second = target.submit(group, new Request(66, 0, -1, 500_000_000), Duration.ofSeconds(20));
            await(target, List.of(first, second));
            assertEquals(AccountModel.Status.SUCCESS, first.join().status());
            assertEquals(AccountModel.Status.INSUFFICIENT_FUNDS, second.join().status());
            target.verify(Duration.ofSeconds(15));
            assertEquals(300_000_000, target.machines().getFirst().snapshot().accounts().get(0).balance());
        }
    }

    @ParameterizedTest
    @CsvSource({"HYPERRAFT,NORMAL", "HYPERRAFT,PRECOMPUTED", "JRAFT,NORMAL", "JRAFT,PRECOMPUTED"})
    void admissionAndShutdownRemainBounded(
            BenchmarkEngine engine, AccountComparisonTarget.Mode mode, @TempDir Path root) {
        var target = AccountComparisonCase.open(engine, mode, root);
        var accepted = new ArrayList<CompletableFuture<Result>>();
        try {
            var group = target.groups().getFirst();
            assertTrue(target.submit(group, new Request(999, 0, 1, 1), Duration.ZERO).isCompletedExceptionally());
            for (int id = 1; id <= 256; id++) {
                accepted.add(target.submit(group, new Request(id, 0, 1, 1), Duration.ofSeconds(20)));
            }
            var next = target.submit(group, new Request(257, 0, 1, 1), Duration.ofSeconds(20));
            // Active result delivery can return a credit while this loop submits.
            // The dedicated blocked-result test verifies a truly full admission window.
            assertTrue(next.isCompletedExceptionally() || accepted.stream().anyMatch(CompletableFuture::isDone),
                    "another request requires a completed predecessor or rejection");
            accepted.add(next);
        } finally {
            target.close();
        }
        assertTrue(accepted.stream().allMatch(CompletableFuture::isDone));
        assertTrue(target.submit(target.groups().getFirst(), new Request(258, 0, 1, 1), Duration.ofSeconds(20))
                .isCompletedExceptionally());
    }

    private static void await(AccountComparisonTarget target, List<CompletableFuture<Result>> results) {
        long deadline = System.nanoTime() + Duration.ofSeconds(25).toNanos();
        while (results.stream().anyMatch(result -> !result.isDone()) && System.nanoTime() < deadline) {
            target.poll();
            LockSupport.parkNanos(100_000);
        }
        assertTrue(results.stream().allMatch(CompletableFuture::isDone));
        results.forEach(CompletableFuture::join);
    }
}

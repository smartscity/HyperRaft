package io.hyperraft.benchmark.account;

import static io.hyperraft.benchmark.account.AccountModel.*;
import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/**
 * Runs actual disk-backed three-node replication, not an in-process apply substitute.
 */
@Timeout(90)
class AccountReplicationTest {
    @Test
    void timeoutDuringLeaderApplyKeepsUnknownOutcomeAndRetryDoesNotDebitAgain(@TempDir Path root)
            throws Exception {
        var machines = new java.util.concurrent.ConcurrentHashMap<io.hyperraft.core.identity.NodeId, PausedMachine>();
        var codec = new AccountCodec();
        try (var fleet = new io.hyperraft.benchmark.BenchmarkNodeFleet(root, 3, 1, 2, (node, group) -> {
            var machine = new PausedMachine();
            machines.put(node, machine);
            return machine;
        }, codec)) {
            var group = fleet.groups().getFirst();
            io.hyperraft.server.HyperRaftServer leader = null;
            long electionDeadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
            while (leader == null && System.nanoTime() < electionDeadline) {
                leader = fleet.servers().stream().filter(server -> server.view(group).role()
                        == io.hyperraft.consensus.leadership.ReplicaRole.LEADER).findFirst().orElse(null);
                Thread.sleep(1);
            }
            assertNotNull(leader);
            var machine = machines.get(leader.config().node().nodeId());
            try (var lane = leader.precomputedLane(group, machine.delegate, codec,
                    io.hyperraft.runtime.config.AppendSettings.defaults())) {
                machine.pause = true;
                var request = new Request(91, 0, -1, 70);
                var response = lane.submit(request, Duration.ofSeconds(3));
                long deadline = System.nanoTime() + Duration.ofSeconds(8).toNanos();
                while (machine.entered.getCount() > 0 && System.nanoTime() < deadline) {
                    lane.poll();
                    Thread.sleep(1);
                }
                assertEquals(0, machine.entered.getCount(), "commit reached paused Leader apply");
                assertEquals(100, machine.delegate.snapshot().accounts().get(0).balance());
                var unsent = lane.submit(new Request(92, 0, -1, 10), Duration.ofMillis(10));
                while ((!response.isDone() || !unsent.isDone()) && System.nanoTime() < deadline) {
                    lane.poll();
                    Thread.sleep(1);
                }
                assertTrue(unsent.isDone(), "queued deadline must not depend on the active apply");
                var expired = assertThrows(java.util.concurrent.CompletionException.class, unsent::join);
                assertEquals(io.hyperraft.runtime.precompute.PrecomputationFailure.Reason.TIMEOUT,
                        ((io.hyperraft.runtime.precompute.PrecomputationFailure) expired.getCause()).reason());
                assertTrue(response.isDone());
                var failure = assertThrows(java.util.concurrent.CompletionException.class, response::join);
                assertEquals(io.hyperraft.runtime.precompute.PrecomputationFailure.Reason.UNKNOWN_OUTCOME,
                        ((io.hyperraft.runtime.precompute.PrecomputationFailure) failure.getCause()).reason());
                machine.release.countDown();
                var retry = lane.submit(request, Duration.ofSeconds(10));
                deadline = System.nanoTime() + Duration.ofSeconds(12).toNanos();
                while (!retry.isDone() && System.nanoTime() < deadline) {
                    lane.poll();
                    Thread.sleep(1);
                }
                assertEquals(30, retry.join().sourceBalance());
                assertEquals(1, machine.delegate.snapshot().receipts().size());
                assertEquals(1, machine.delegate.snapshot().outbox().size());
                leader.captureSnapshot(group).get(10, java.util.concurrent.TimeUnit.SECONDS);
            } finally {
                machine.release.countDown();
            }
            var oldNode = leader.config().node().nodeId();
            var restored = fleet.restart(oldNode);
            assertEquals(30, machines.get(oldNode).delegate.snapshot().accounts().get(0).balance());
            assertEquals(1, machines.get(oldNode).delegate.snapshot().receipts().size());
            assertTrue(restored.applyView(group).appliedIndex() > 0);
        } finally {
            machines.values().forEach(machine -> machine.release.countDown());
        }
    }

    private static final class PausedMachine implements io.hyperraft.core.state.SnapshotStateMachine {
        private final AccountStateMachine delegate = new AccountStateMachine(100);
        private final java.util.concurrent.CountDownLatch entered = new java.util.concurrent.CountDownLatch(1);
        private final java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
        private volatile boolean pause;

        @Override
        public <R> R apply(io.hyperraft.core.command.Command<R> command) {
            if (pause) {
                entered.countDown();
                try {
                    if (!release.await(15, java.util.concurrent.TimeUnit.SECONDS)) {
                        throw new IllegalStateException("test apply release timeout");
                    }
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(interrupted);
                }
            }
            return delegate.apply(command);
        }

        @Override
        public <R> R query(io.hyperraft.core.query.Query<R> query) {
            return delegate.query(query);
        }

        @Override
        public io.hyperraft.core.snapshot.SnapshotImage capture() {
            return delegate.capture();
        }

        @Override
        public io.hyperraft.core.snapshot.SnapshotImage readSnapshot(java.io.InputStream input)
                throws java.io.IOException {
            return delegate.readSnapshot(input);
        }

        @Override
        public void restore(io.hyperraft.core.snapshot.SnapshotImage image) {
            delegate.restore(image);
        }
    }

    @Test
    void realResultReplicationPreservesResultsAndIdempotency(@TempDir Path root) throws Exception {
        try (var cluster = new AccountWorkload(root, 2, AccountWorkload.Mode.RESULTS, 32, 100)) {
            var group = cluster.groups().getFirst();
            var first = new Request(1, 0, -1, 70);
            var futures = new ArrayList<CompletableFuture<Result>>();
            futures.add(cluster.submit(group, first, Duration.ofSeconds(20)));
            futures.add(cluster.submit(group, new Request(2, 0, -1, 50), Duration.ofSeconds(20)));
            futures.add(cluster.submit(cluster.groups().getLast(), new Request(1, 0, 1, 50), Duration.ofSeconds(20)));
            await(cluster, futures);
            assertEquals(Status.SUCCESS, futures.get(0).join().status());
            assertEquals(30, futures.get(0).join().sourceBalance());
            assertEquals(Status.INSUFFICIENT_FUNDS, futures.get(1).join().status());
            assertEquals(Status.SUCCESS, futures.get(2).join().status());
            cluster.verify(Duration.ofSeconds(10));
            for (var server : cluster.servers()) {
                var machine = cluster.machine(server.config().node().nodeId(), group);
                assertEquals(30, machine.snapshot().accounts().get(0).balance());
                assertEquals(2, machine.snapshot().receipts().size());
                assertEquals(1, machine.snapshot().outbox().size());
                assertEquals(0, machine.commandCalculations(), "followers apply results without business calculation");
                if (server != cluster.leader(group)) {
                    assertEquals(0, machine.preparedRequests());
                }
            }
            // Treat the first response as lost; retry its business ID explicitly.
            var retried = cluster.submit(group, first, Duration.ofSeconds(20));
            await(cluster, java.util.List.of(retried));
            assertEquals(futures.getFirst().join(), retried.join());
            cluster.verify(Duration.ofSeconds(10));
            var leader = cluster.leader(group);
            leader.captureSnapshot(group).get(15, java.util.concurrent.TimeUnit.SECONDS);
            assertEquals(30, cluster.machine(leader.config().node().nodeId(), group)
                    .snapshot().accounts().get(0).balance());
        }
    }

    private static void await(AccountWorkload cluster, java.util.List<? extends CompletableFuture<?>> results) {
        long deadline = System.nanoTime() + Duration.ofSeconds(25).toNanos();
        while (results.stream().anyMatch(result -> !result.isDone()) && System.nanoTime() < deadline) {
            cluster.poll();
            java.util.concurrent.locks.LockSupport.parkNanos(100_000);
        }
        assertTrue(results.stream().allMatch(CompletableFuture::isDone));
        results.forEach(CompletableFuture::join);
    }
}

package io.hyperraft.benchmark;

import static org.junit.jupiter.api.Assertions.*;

import io.hyperraft.benchmark.account.AccountCodec;
import io.hyperraft.benchmark.account.AccountModel.Request;
import io.hyperraft.benchmark.account.AccountModel.Result;
import io.hyperraft.benchmark.account.AccountStateMachine;
import io.hyperraft.consensus.leadership.ReplicaRole;
import io.hyperraft.core.command.Command;
import io.hyperraft.server.HyperRaftServer;
import io.hyperraft.transport.codec.CommandCodec;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/**
 * Holds actual result encoding to prove admission bounds without racing completion.
 */
@Timeout(90)
class HyperRaftNormalLaneTest {
    @Test
    void fullWindowRejectsAndPublishedResultsReturnCredits(@TempDir Path root) throws Exception {
        var codec = new HeldResults();
        var machines = new ArrayList<AccountStateMachine>();
        try (var fleet = new BenchmarkNodeFleet(root, 3, 1, 2, (node, group) -> {
            var machine = new AccountStateMachine(1_000_000);
            machines.add(machine);
            return machine;
        }, codec)) {
            var group = fleet.groups().getFirst();
            HyperRaftServer leader = null;
            long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
            while (leader == null && System.nanoTime() < deadline) {
                leader = fleet.servers().stream().filter(server ->
                        server.view(group).role() == ReplicaRole.LEADER).findFirst().orElse(null);
                if (leader == null) {
                    LockSupport.parkNanos(1_000_000);
                }
            }
            assertNotNull(leader, "native leader readiness");
            var machine = machines.get(fleet.servers().indexOf(leader));
            try (var lane = new HyperRaftNormalLane(group, leader, machine, codec)) {
                var accepted = new ArrayList<CompletableFuture<Result>>();
                try {
                    accepted.add(lane.submit(new Request(1, 0, 1, 1), Duration.ofSeconds(30)));
                    assertTrue(codec.entered.await(15, TimeUnit.SECONDS), "hold first result before publication");
                    for (int id = 2; id <= 256; id++) {
                        accepted.add(lane.submit(new Request(id, 0, 1, 1), Duration.ofSeconds(30)));
                    }
                    assertTrue(accepted.stream().noneMatch(CompletableFuture::isDone));
                    assertTrue(lane.submit(new Request(257, 0, 1, 1), Duration.ofSeconds(30))
                            .isCompletedExceptionally(), "all 256 unresolved credits are occupied");
                } finally {
                    codec.release.countDown();
                }
                CompletableFuture.allOf(accepted.toArray(CompletableFuture[]::new)).get(30, TimeUnit.SECONDS);
                for (int i = 0; i < accepted.size(); i++) {
                    assertEquals(i + 1, accepted.get(i).join().id());
                }
                assertEquals(257, lane.submit(new Request(257, 0, 1, 1), Duration.ofSeconds(20))
                        .get(20, TimeUnit.SECONDS).id(), "completion returns admission credits without poll");
            } finally {
                codec.release.countDown();
            }
        }
    }

    /**
     * Test-only codec decorator holds the Leader's first encoded business result.
     */
    private static final class HeldResults implements CommandCodec {
        private final AccountCodec delegate = new AccountCodec();
        private final CountDownLatch entered = new CountDownLatch(1);
        private final CountDownLatch release = new CountDownLatch(1);

        @Override
        public byte[] encode(Command<?> command) {
            return delegate.encode(command);
        }

        @Override
        public Command<?> decode(byte[] bytes) {
            return delegate.decode(bytes);
        }

        @Override
        public <R> byte[] encodeResult(Command<R> command, R result) {
            entered.countDown();
            try {
                if (!release.await(30, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("test did not release result encoding");
                }
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(interrupted);
            }
            return delegate.encodeResult(command, result);
        }

        @Override
        public <R> R decodeResult(Command<R> command, byte[] bytes) {
            return delegate.decodeResult(command, bytes);
        }
    }
}

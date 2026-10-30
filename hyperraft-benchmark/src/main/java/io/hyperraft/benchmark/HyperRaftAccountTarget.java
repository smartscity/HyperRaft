package io.hyperraft.benchmark;

import io.hyperraft.benchmark.account.AccountCodec;
import io.hyperraft.benchmark.account.AccountModel.Request;
import io.hyperraft.benchmark.account.AccountModel.Result;
import io.hyperraft.benchmark.account.AccountModel.State;
import io.hyperraft.benchmark.account.AccountStateMachine;
import io.hyperraft.consensus.leadership.ReplicaRole;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.runtime.config.AppendSettings;
import io.hyperraft.runtime.precompute.PrecomputedLane;
import io.hyperraft.server.HyperRaftServer;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.locks.LockSupport;

/**
 * Owns an account fleet and embedded normal or precomputed write admission.
 *
 * <p>Normal append futures are only local durability receipts. This adapter waits
 * for committed application and reads the immutable business receipt before
 * completing a request. All pending state is caller-owned and bounded at 256.
 */
final class HyperRaftAccountTarget implements AccountComparisonTarget {
    private record Pending(Request request, long deadline, CompletableFuture<LogEntry> append,
                           CompletableFuture<Result> result) {}

    private final List<AccountStateMachine> machines = new ArrayList<>();
    private final AccountCodec codec = new AccountCodec();
    private final BenchmarkNodeFleet fleet;
    private final HyperRaftServer leader;
    private final AccountStateMachine machine;
    private final long term;
    private final PrecomputedLane<Request, State, Result> prepared;
    private final List<Pending> pending = new ArrayList<>();
    private boolean closed;

    HyperRaftAccountTarget(Path root, Mode mode, long balance) {
        fleet = new BenchmarkNodeFleet(root, 3, 1, 2, (node, group) -> {
            var state = new AccountStateMachine(balance, node.value());
            machines.add(state);
            return state;
        }, codec);
        try {
            leader = awaitLeader();
            term = leader.view(group()).currentTerm();
            machine = machines.get(fleet.servers().indexOf(leader));
            awaitAppliedBarrier();
            prepared = mode == Mode.PRECOMPUTED
                    ? leader.precomputedLane(group(), machine, codec,
                            new AppendSettings(256, 1024 * 1024, 32, 48 * 1024, Duration.ZERO))
                    : null;
        } catch (RuntimeException failure) {
            fleet.close();
            throw failure;
        }
    }

    private GroupId group() {
        return fleet.groups().getFirst();
    }

    private HyperRaftServer awaitLeader() {
        long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        while (System.nanoTime() < deadline) {
            var leaders = fleet.servers().stream().filter(server ->
                    server.view(group()).role() == ReplicaRole.LEADER).toList();
            if (leaders.size() == 1) {
                return leaders.getFirst();
            }
            LockSupport.parkNanos(1_000_000);
        }
        throw new IllegalStateException("account leader readiness timeout");
    }

    private void awaitAppliedBarrier() {
        long deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
        var barrier = leader.replica(group()).readIndex(deadline);
        while (System.nanoTime() < deadline) {
            if (barrier.isDone() && leader.applyView(group()).appliedIndex() >= barrier.join()) {
                return;
            }
            LockSupport.parkNanos(100_000);
        }
        throw new IllegalStateException("account startup apply barrier timeout");
    }

    @Override
    public List<GroupId> groups() {
        return fleet.groups();
    }

    @Override
    public CompletableFuture<Result> submit(GroupId group, Request request, Duration timeout) {
        if (closed || !group().equals(group) || timeout.isNegative() || timeout.isZero()
                || pending.size() >= 256) {
            return CompletableFuture.failedFuture(new IllegalStateException("account admission rejected"));
        }
        if (prepared != null) {
            return prepared.submit(request, timeout);
        }
        var result = new CompletableFuture<Result>();
        pending.add(new Pending(request, System.nanoTime() + timeout.toNanos(),
                leader.replica(group).append(codec.encode(request), null, term), result));
        return result;
    }

    @Override
    public boolean poll() {
        if (prepared != null) {
            return prepared.poll();
        }
        int before = pending.size();
        var iterator = pending.iterator();
        while (iterator.hasNext()) {
            Pending write = iterator.next();
            try {
                var view = leader.view(group());
                if (!view.running() || view.role() != ReplicaRole.LEADER || view.currentTerm() != term
                        || System.nanoTime() >= write.deadline()) {
                    throw new IllegalStateException("UNKNOWN_OUTCOME: account term changed or timed out");
                }
                if (!write.append().isDone()) {
                    continue;
                }
                long index = write.append().join().index();
                if (view.commitIndex() < index || leader.applyView(group()).appliedIndex() < index) {
                    continue;
                }
                var fact = machine.snapshot().receipts().get(write.request().id());
                if (fact == null || !fact.request().equals(write.request())) {
                    throw new IllegalStateException("account receipt unavailable or conflicting");
                }
                io.hyperraft.benchmark.diagnostics.AccountStageTrace.emit("BIND",
                        view.nodeId().value(), write.request().id(), index, index, 0, 0);
                Result value = fact.result();
                write.result().complete(codec.decodeResult(write.request(), codec.encodeResult(write.request(), value)));
            } catch (RuntimeException failure) {
                write.result().completeExceptionally(failure);
            }
            iterator.remove();
        }
        return pending.size() != before;
    }

    @Override
    public void verify(Duration timeout) {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (System.nanoTime() < deadline) {
            State state = machine.snapshot();
            if (machines.stream().allMatch(replica -> state.equals(replica.snapshot()))) {
                return;
            }
            poll();
            LockSupport.parkNanos(100_000);
        }
        throw new IllegalStateException("account replica divergence");
    }

    @Override
    public long committedIndex() {
        return leader.view(group()).commitIndex();
    }

    @Override
    public List<AccountStateMachine> machines() {
        return List.copyOf(machines);
    }

    @Override
    public void close() {
        closed = true;
        pending.forEach(write -> write.result().completeExceptionally(
                new IllegalStateException("UNKNOWN_OUTCOME: account target closed")));
        pending.clear();
        if (prepared != null) {
            prepared.close();
        }
        fleet.close();
    }
}

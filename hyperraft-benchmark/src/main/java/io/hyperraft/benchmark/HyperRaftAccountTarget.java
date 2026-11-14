package io.hyperraft.benchmark;

import io.hyperraft.transport.codec.CommandCodec;
import io.hyperraft.benchmark.account.AccountModel.Request;
import io.hyperraft.benchmark.account.AccountModel.Result;
import io.hyperraft.benchmark.account.AccountModel.State;
import io.hyperraft.benchmark.account.AccountStateMachine;
import io.hyperraft.consensus.leadership.ReplicaRole;
import io.hyperraft.core.identity.GroupId;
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
 * <p>Normal writes use production Apply-driven result notification and decode the
 * encoded business response. No commit/Apply status is polled for completion.
 * Pending adapter futures are bounded at 256.
 */
final class HyperRaftAccountTarget implements AccountComparisonTarget {
    private final List<AccountStateMachine> machines = new ArrayList<>();
    private final CommandCodec codec;
    private final BenchmarkNodeFleet fleet;
    private final HyperRaftServer leader;
    private final AccountStateMachine machine;
    private final PrecomputedLane<Request, State, Result> prepared;
    private final HyperRaftNormalLane normal;
    private boolean closed;

    HyperRaftAccountTarget(Path root, Mode mode, long balance) {
        codec = AccountBenchmarkCodecs.forMode(mode);
        fleet = new BenchmarkNodeFleet(root, 3, 1, 2, (node, group) -> {
            var state = new AccountStateMachine(balance, node.value());
            machines.add(state);
            return state;
        }, codec);
        try {
            leader = awaitLeader();
            machine = machines.get(fleet.servers().indexOf(leader));
            awaitAppliedBarrier();
            normal = new HyperRaftNormalLane(group(), leader, machine, codec);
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
    public java.util.Map<String, Object> nativeSettings() {
        return java.util.Map.of("observability", fleet.observationSettings(),
                "replicationPolicy", fleet.replicationSettings());
    }

    @Override
    public List<GroupId> groups() {
        return fleet.groups();
    }

    @Override
    public CompletableFuture<Result> submit(GroupId group, Request request, Duration timeout) {
        if (closed || !group().equals(group) || timeout.isNegative() || timeout.isZero()) {
            return CompletableFuture.failedFuture(new IllegalStateException("account admission rejected"));
        }
        return prepared == null ? normal.submit(request, timeout) : prepared.submit(request, timeout);
    }

    @Override
    public boolean poll() {
        return prepared == null ? normal.poll() : prepared.poll();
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

    /**
     * Reads existing immutable views; no protocol collection is inspected directly.
     */
    @Override
    public SingleWriteReadiness.Snapshot readiness() {
        var replicas = fleet.servers().stream().map(server -> {
            var view = server.view(group());
            var apply = server.applyView(group());
            return new SingleWriteReadiness.Replica(view.nodeId().value(),
                    view.leaderId() == null ? "" : view.leaderId().value(),
                    view.role() == ReplicaRole.LEADER, view.lastLogIndex(),
                    view.commitIndex(), apply.appliedIndex(), view.running()
                            && view.failure() == null && apply.failure() == null && !apply.pendingApply());
        }).toList();
        return new SingleWriteReadiness.Snapshot(leader.view(group()).currentTerm(), replicas);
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
        normal.close();
        if (prepared != null) {
            prepared.close();
        }
        fleet.close();
    }
}

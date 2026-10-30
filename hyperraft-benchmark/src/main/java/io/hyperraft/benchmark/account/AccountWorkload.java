package io.hyperraft.benchmark.account;

import static io.hyperraft.benchmark.account.AccountModel.*;
import io.hyperraft.benchmark.BenchmarkNodeFleet;
import io.hyperraft.consensus.leadership.ReplicaRole;
import io.hyperraft.core.command.Command;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.runtime.config.AppendSettings;
import io.hyperraft.runtime.precompute.Precomputation;
import io.hyperraft.runtime.precompute.PrecomputedLane;
import io.hyperraft.server.HyperRaftServer;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/**
 * Runs account business lanes over the same real three-node Aeron fleet as Counter.
 *
 * <p>Both strategies use identical embedded business ingress and batch limits.
 * Commands replicate intents; results replicate COW changes. Neither strategy
 * bypasses Raft durability, majority commit or local apply. The calling business
 * thread drives all lanes; the fixture creates no per-Group thread.
 */
public final class AccountWorkload implements AccountLoadTarget {
    public enum Mode { COMMANDS, RESULTS }

    private final BenchmarkNodeFleet fleet;
    private final Map<String, AccountStateMachine> machines = new LinkedHashMap<>();
    private final Map<GroupId, PrecomputedLane<Request, State, Result>> lanes = new LinkedHashMap<>();
    private final AccountCodec codec = new AccountCodec();

    public AccountWorkload(Path root, int groups, Mode mode, int batchSize, long balance) {
        fleet = new BenchmarkNodeFleet(root, 3, groups, 2, (node, group) -> {
            var machine = new AccountStateMachine(balance);
            machines.put(key(node, group), machine);
            return machine;
        }, codec);
        long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        try {
            for (GroupId group : fleet.groups()) {
                HyperRaftServer leader;
                while ((leader = leader(group)) == null) {
                    if (System.nanoTime() >= deadline) {
                        throw new IllegalStateException("account leader timeout");
                    }
                    java.util.concurrent.locks.LockSupport.parkNanos(1_000_000);
                }
                AccountStateMachine machine = machine(leader.config().node().nodeId(), group);
                Precomputation<Request, State, Result> strategy = mode == Mode.RESULTS ? machine
                        : new Precomputation<>() {
                            @Override
                            public State snapshot() {
                                return machine.snapshot();
                            }

                            @Override
                            public Command<List<Result>> prepare(State snapshot, List<Request> requests) {
                                return new Commands(requests);
                            }

                            @Override
                            public int requestBytes(Request request) {
                                return machine.requestBytes(request);
                            }
                        };
                lanes.put(group, leader.precomputedLane(group, strategy, codec,
                        new AppendSettings(256, 1024 * 1024, batchSize, 48 * 1024, Duration.ZERO)));
            }
        } catch (RuntimeException failure) {
            close();
            throw failure;
        }
    }

    public List<GroupId> groups() {
        return fleet.groups();
    }

    public List<HyperRaftServer> servers() {
        return fleet.servers();
    }

    public AccountStateMachine machine(NodeId node, GroupId group) {
        return machines.get(key(node, group));
    }

    public CompletableFuture<Result> submit(GroupId group, Request request, Duration timeout) {
        return lanes.get(group).submit(request, timeout);
    }

    /**
     * Advances each business lane once; no lane waits for disk or application.
     */
    public boolean poll() {
        boolean progress = false;
        for (var lane : lanes.values()) {
            progress |= lane.poll();
        }
        return progress;
    }

    public HyperRaftServer leader(GroupId group) {
        HyperRaftServer leader = null;
        for (var server : fleet.servers()) {
            if (server.running() && server.view(group).role() == ReplicaRole.LEADER) {
                if (leader != null) {
                    return null;
                }
                leader = server;
            }
        }
        return leader;
    }

    /**
     * Requires all replicas' complete immutable business states to agree.
     */
    public void verify(Duration timeout) {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (System.nanoTime() < deadline) {
            boolean equal = true;
            for (GroupId group : groups()) {
                State first = machine(fleet.nodes().getFirst(), group).snapshot();
                for (NodeId node : fleet.nodes()) {
                    equal &= first.equals(machine(node, group).snapshot());
                }
            }
            if (equal) {
                return;
            }
            poll();
            java.util.concurrent.locks.LockSupport.parkNanos(100_000);
        }
        throw new IllegalStateException("account replicas did not converge");
    }

    private static String key(NodeId node, GroupId group) {
        return node.value() + "/" + group.value();
    }

    @Override
    public void close() {
        lanes.values().forEach(PrecomputedLane::close);
        fleet.close();
    }
}

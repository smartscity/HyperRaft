package io.hyperraft.benchmark;

import io.hyperraft.benchmark.account.AccountModel.Request;
import io.hyperraft.benchmark.account.AccountModel.Result;
import io.hyperraft.benchmark.account.AccountStateMachine;
import io.hyperraft.consensus.leadership.ReplicaRole;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.server.HyperRaftServer;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.locks.LockSupport;

/**
 * Composes shared HyperRaft node lifetimes and one bounded normal lane per Group.
 *
 * <p>The benchmark thread owns registries and lifecycle. Server factories create
 * independent account machines on the existing shared Apply stripes and workers.
 */
final class HyperRaftMatrixFleet implements MatrixAccountFleet {
    private record Group(List<AccountStateMachine> machines, HyperRaftServer leader,
                         HyperRaftNormalLane lane) {}
    private final BenchmarkNodeFleet fleet;
    private final Map<GroupId, Group> groups = new LinkedHashMap<>();

    HyperRaftMatrixFleet(Path root, int count, int payload) {
        var machines = new LinkedHashMap<GroupId, List<AccountStateMachine>>();
        var codec = AccountBenchmarkCodecs.forPayload(payload);
        fleet = new BenchmarkNodeFleet(root, 3, count, 2, (node, group) -> {
            var machine = new AccountStateMachine(BALANCE, node.value());
            machines.computeIfAbsent(group, key -> new ArrayList<>()).add(machine);
            return machine;
        }, codec);
        try {
            for (var group : fleet.groups()) {
                var leader = awaitLeader(group);
                awaitBarrier(group, leader);
                var replicas = List.copyOf(machines.get(group));
                var machine = replicas.get(fleet.servers().indexOf(leader));
                groups.put(group, new Group(replicas, leader,
                        new HyperRaftNormalLane(group, leader, machine, codec)));
            }
        } catch (RuntimeException failure) {
            try {
                close();
            } catch (RuntimeException cleanup) {
                failure.addSuppressed(cleanup);
            }
            throw failure;
        }
    }

    private HyperRaftServer awaitLeader(GroupId group) {
        long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        while (System.nanoTime() < deadline) {
            var leaders = fleet.servers().stream()
                    .filter(server -> server.view(group).role() == ReplicaRole.LEADER).toList();
            if (leaders.size() == 1) {
                return leaders.getFirst();
            }
            LockSupport.parkNanos(1_000_000);
        }
        throw new IllegalStateException("matrix Leader timeout: " + group);
    }

    private void awaitBarrier(GroupId group, HyperRaftServer leader) {
        long deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
        var barrier = leader.replica(group).readIndex(deadline);
        while (System.nanoTime() < deadline) {
            if (barrier.isDone() && leader.applyView(group).appliedIndex() >= barrier.join()) {
                return;
            }
            LockSupport.parkNanos(100_000);
        }
        throw new IllegalStateException("matrix Apply barrier timeout: " + group);
    }

    @Override
    public List<GroupId> groups() {
        return fleet.groups();
    }

    @Override
    public CompletableFuture<Result> submit(GroupId group, Request request, Duration timeout) {
        return groups.get(group).lane().submit(request, timeout);
    }

    @Override
    public boolean poll() {
        boolean progress = false;
        for (var group : groups.values()) {
            progress |= group.lane().poll();
        }
        return progress;
    }

    @Override
    public List<AccountStateMachine> machines(GroupId group) {
        return groups.get(group).machines();
    }

    @Override
    public Map<String, Long> committed() {
        var result = new LinkedHashMap<String, Long>();
        groups.forEach((id, group) -> result.put(id.value(), group.leader().view(id).commitIndex()));
        return result;
    }

    @Override
    public Map<String, Object> nativeSettings() {
        return Map.of("replicationWindowRequested", Integer.getInteger("benchmark.replication.requests", 1),
                "nodes", 3, "groups", groups.size(), "applyStripesPerNode", 2,
                "appendEntries", Integer.getInteger("benchmark.append.entries", 32),
                "appendBytes", 49152, "batchWaitNanos", 0,
                "durability", "Durable log and recovery metadata before committed Apply success",
                "observability", fleet.observationSettings(),
                "replicationPolicy", fleet.replicationSettings());
    }

    @Override
    public Map<String, String> physicalMetrics() {
        if (!Boolean.getBoolean("benchmark.observe")) {
            return Map.of("status", "NOT_MEASURED");
        }
        var result = new LinkedHashMap<String, String>();
        for (int i = 0; i < fleet.servers().size(); i++) {
            try {
                var address = fleet.servers().get(i).metricsAddress();
                var connection = new java.net.URI("http://127.0.0.1:" + address.getPort()
                        + "/metrics").toURL().openConnection();
                connection.setConnectTimeout(2000);
                connection.setReadTimeout(2000);
                try (var input = connection.getInputStream()) {
                    result.put(fleet.nodes().get(i).value(),
                            new String(input.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
                }
            } catch (Exception failure) {
                throw new IllegalStateException("matrix physical metrics unavailable", failure);
            }
        }
        return result;
    }

    @Override
    public void verify(Duration timeout) {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (System.nanoTime() < deadline) {
            if (groups.values().stream().allMatch(group -> historiesAgree(group.machines()))) {
                return;
            }
            poll();
            LockSupport.parkNanos(100_000);
        }
        throw new IllegalStateException("matrix replica divergence");
    }

    /**
     * Compares one observation against a fixed immutable history reference.
     *
     * <p>Repeatedly reading a moving reference can accept different revisions
     * during one scan. This post-work check does not replace request completion
     * or claim a linearizable snapshot of concurrently changing replicas.
     */
    static boolean historiesAgree(List<AccountStateMachine> machines) {
        var expected = machines.getFirst().snapshot();
        return machines.stream().allMatch(machine -> expected.equals(machine.snapshot()));
    }

    @Override
    public void close() {
        groups.values().forEach(group -> group.lane().close());
        fleet.close();
    }
}

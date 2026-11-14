package io.hyperraft.benchmark;

import com.alipay.sofa.jraft.entity.PeerId;
import io.hyperraft.benchmark.account.AccountModel.Request;
import io.hyperraft.benchmark.account.AccountModel.Result;
import io.hyperraft.benchmark.account.AccountStateMachine;
import io.hyperraft.core.identity.GroupId;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.locks.LockSupport;

/**
 * Shares three native TCP listeners across the finite account Group set.
 *
 * <p>Each Group has independent JRaft storage/FSM ownership and a caller-driven
 * bounded lane. Startup or shutdown failure attempts cleanup of every node.
 */
final class JraftMatrixFleet implements MatrixAccountFleet {
    private record Group(JraftAccountReplica leader, JraftAccountLane lane) {}
    private final List<GroupId> ids;
    private final List<JraftAccountNode> nodes = new ArrayList<>();
    private final Map<GroupId, Group> groups = new LinkedHashMap<>();

    JraftMatrixFleet(Path root, int count, int payload) {
        ids = java.util.stream.IntStream.rangeClosed(1, count)
                .mapToObj(index -> new GroupId("group-" + index)).toList();
        var codec = AccountBenchmarkCodecs.forPayload(payload);
        try (var ports = new BenchmarkTcpPorts(3)) {
            var peers = ports.ports().stream().map(port -> new PeerId("127.0.0.1", port)).toList();
            for (int i = 0; i < peers.size(); i++) {
                var directory = Files.createDirectories(root.resolve("node-" + i));
                ports.release(i);
                nodes.add(new JraftAccountNode(directory, peers.get(i), peers, ids, BALANCE, codec));
            }
            for (var id : ids) {
                var leader = awaitLeader(id);
                awaitBarrier(leader);
                groups.put(id, new Group(leader, new JraftAccountLane(leader, AccountComparisonTarget.Mode.NORMAL)));
            }
        } catch (Exception failure) {
            try {
                close();
            } catch (RuntimeException cleanup) {
                failure.addSuppressed(cleanup);
            }
            throw new IllegalStateException("matrix JRaft startup failed", failure);
        }
    }

    private JraftAccountReplica awaitLeader(GroupId group) {
        long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        while (System.nanoTime() < deadline) {
            var leaders = nodes.stream().map(node -> node.replica(group))
                    .filter(replica -> replica.node().isLeader() && replica.machine().term() > 0).toList();
            if (leaders.size() == 1) {
                return leaders.getFirst();
            }
            LockSupport.parkNanos(1_000_000);
        }
        throw new IllegalStateException("matrix JRaft Leader timeout: " + group);
    }

    private void awaitBarrier(JraftAccountReplica leader) {
        var barrier = new CompletableFuture<Long>();
        leader.node().readIndex(new byte[0], new com.alipay.sofa.jraft.closure.ReadIndexClosure() {
            @Override
            public void run(com.alipay.sofa.jraft.Status status, long index, byte[] context) {
                if (status.isOk()) {
                    barrier.complete(index);
                } else {
                    barrier.completeExceptionally(new IllegalStateException("matrix ReadIndex: " + status));
                }
            }
        });
        long deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
        while (System.nanoTime() < deadline) {
            if (barrier.isDone() && leader.node().getLastAppliedLogIndex() >= barrier.join()) {
                return;
            }
            LockSupport.parkNanos(100_000);
        }
        throw new IllegalStateException("matrix JRaft Apply barrier timeout");
    }

    @Override
    public List<GroupId> groups() {
        return ids;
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
        return nodes.stream().map(node -> node.replica(group).machine().account()).toList();
    }

    @Override
    public Map<String, Long> committed() {
        var result = new LinkedHashMap<String, Long>();
        groups.forEach((id, group) -> result.put(id.value(), group.leader().node().getLastCommittedIndex()));
        return result;
    }

    @Override
    public Map<String, Object> nativeSettings() {
        var options = groups.values().iterator().next().leader().node().getOptions();
        var raft = options.getRaftOptions();
        return Map.ofEntries(Map.entry("nodes", 3), Map.entry("groups", ids.size()),
                Map.entry("rpcListeners", nodes.size()), Map.entry("sync", raft.isSync()),
                Map.entry("syncMeta", raft.isSyncMeta()), Map.entry("pipeline", raft.isReplicatorPipeline()),
                Map.entry("maxReplicatorInflightMsgs", raft.getMaxReplicatorInflightMsgs()),
                Map.entry("maxEntriesSize", raft.getMaxEntriesSize()),
                Map.entry("maxByteCountPerRpc", raft.getMaxByteCountPerRpc()),
                Map.entry("maxBodySize", raft.getMaxBodySize()),
                Map.entry("replicationPolicy", BenchmarkReplicationPolicy.jraft(raft)),
                Map.entry("maxAppendBufferSize", raft.getMaxAppendBufferSize()),
                Map.entry("maxLogsInMemoryBytes", raft.getMaxLogsInMemoryBytes()),
                Map.entry("applyBatch", raft.getApplyBatch()),
                Map.entry("disruptorBufferSize", raft.getDisruptorBufferSize()),
                Map.entry("enableMetrics", options.isEnableMetrics()),
                Map.entry("observability", nodes.stream().flatMap(node -> ids.stream()
                        .map(id -> Map.<String, Object>of("enableMetrics",
                                node.replica(id).node().getOptions().isEnableMetrics()))).toList()),
                Map.entry("scope", "configuration; not observed batch size or window occupancy"));
    }

    @Override
    public void verify(Duration timeout) {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (System.nanoTime() < deadline) {
            boolean equal = true;
            for (var id : ids) {
                var expected = groups.get(id).leader().machine().account().snapshot();
                equal &= nodes.stream().allMatch(node -> node.replica(id).machine().failure() == null
                        && expected.equals(node.replica(id).machine().account().snapshot()));
            }
            if (equal) {
                return;
            }
            poll();
            LockSupport.parkNanos(100_000);
        }
        throw new IllegalStateException("matrix JRaft replica divergence");
    }

    @Override
    public void close() {
        groups.values().forEach(group -> group.lane().close());
        RuntimeException failure = null;
        for (var node : nodes) {
            try {
                node.close();
            } catch (RuntimeException cleanup) {
                if (failure == null) {
                    failure = new IllegalStateException("matrix JRaft cleanup failed");
                }
                failure.addSuppressed(cleanup);
            }
        }
        if (failure != null) {
            throw failure;
        }
    }
}

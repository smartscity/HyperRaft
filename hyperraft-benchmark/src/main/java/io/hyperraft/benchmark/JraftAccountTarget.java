package io.hyperraft.benchmark;

import com.alipay.sofa.jraft.entity.PeerId;
import io.hyperraft.benchmark.account.AccountModel.Request;
import io.hyperraft.benchmark.account.AccountModel.Result;
import io.hyperraft.benchmark.account.AccountStateMachine;
import io.hyperraft.core.identity.GroupId;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.locks.LockSupport;

/**
 * Three native durable JRaft replicas for the shared single-Group account load.
 *
 * <p>The caller owns lifecycle and the lane. Independent native files and loopback
 * TCP are retained; the adapter does not substitute local apply for consensus.
 */
final class JraftAccountTarget implements AccountComparisonTarget {
    private static final GroupId GROUP = new GroupId("group-1");
    private final List<JraftAccountNode> nodes = new ArrayList<>();
    private final JraftAccountReplica leader;
    private final JraftAccountLane lane;

    JraftAccountTarget(Path root, Mode mode, long balance) {
        var codec = AccountBenchmarkCodecs.forMode(mode);
        try (var ports = new BenchmarkTcpPorts(3)) {
            var peers = ports.ports().stream().map(port -> new PeerId("127.0.0.1", port)).toList();
            for (int i = 0; i < peers.size(); i++) {
                Path directory = Files.createDirectories(root.resolve("node-" + i));
                ports.release(i);
                nodes.add(new JraftAccountNode(directory,
                        peers.get(i), peers, List.of(GROUP), balance, codec));
            }
            leader = awaitLeader();
            awaitAppliedBarrier();
            lane = new JraftAccountLane(leader, mode);
        } catch (IOException | RuntimeException failure) {
            nodes.forEach(JraftAccountNode::close);
            throw new IllegalStateException("JRaft account startup failed", failure);
        }
    }

    private JraftAccountReplica awaitLeader() {
        long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        while (System.nanoTime() < deadline) {
            var leaders = nodes.stream().map(node -> node.replica(GROUP)).filter(node -> node.node().isLeader()
                    && node.machine().term() > 0).toList();
            if (leaders.size() == 1) {
                return leaders.getFirst();
            }
            LockSupport.parkNanos(1_000_000);
        }
        throw new IllegalStateException("JRaft account leader readiness timeout");
    }

    private void awaitAppliedBarrier() {
        var barrier = new CompletableFuture<Long>();
        leader.node().readIndex(new byte[0], new com.alipay.sofa.jraft.closure.ReadIndexClosure() {
            @Override
            public void run(com.alipay.sofa.jraft.Status status, long index, byte[] context) {
                if (status.isOk()) {
                    barrier.complete(index);
                } else {
                    barrier.completeExceptionally(new IllegalStateException("startup ReadIndex: " + status));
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
        throw new IllegalStateException("JRaft account startup apply barrier timeout");
    }

    /**
     * Reads effective Leader options rather than echoing requested system properties.
     */
    @Override
    public java.util.Map<String, Object> nativeSettings() {
        var raft = leader.node().getOptions().getRaftOptions();
        return java.util.Map.ofEntries(
                java.util.Map.entry("maxReplicatorInflightMsgs", raft.getMaxReplicatorInflightMsgs()),
                java.util.Map.entry("maxEntriesSize", raft.getMaxEntriesSize()),
                java.util.Map.entry("maxByteCountPerRpc", raft.getMaxByteCountPerRpc()),
                java.util.Map.entry("maxBodySize", raft.getMaxBodySize()),
                java.util.Map.entry("replicationPolicy", BenchmarkReplicationPolicy.jraft(raft)),
                java.util.Map.entry("applyBatch", raft.getApplyBatch()),
                java.util.Map.entry("pipeline", raft.isReplicatorPipeline()),
                java.util.Map.entry("sync", raft.isSync()),
                java.util.Map.entry("syncMeta", raft.isSyncMeta()),
                java.util.Map.entry("disruptorBufferSize", raft.getDisruptorBufferSize()),
                java.util.Map.entry("observability", nodes.stream().map(node -> java.util.Map.<String, Object>of(
                        "enableMetrics", node.replica(GROUP).node().getOptions().isEnableMetrics())).toList()));
    }

    @Override
    public List<GroupId> groups() {
        return List.of(GROUP);
    }

    @Override
    public CompletableFuture<Result> submit(GroupId group, Request request, Duration timeout) {
        if (!GROUP.equals(group)) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("unknown account Group"));
        }
        return lane.submit(request, timeout);
    }

    @Override
    public boolean poll() {
        return lane.poll();
    }

    @Override
    public void verify(Duration timeout) {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (System.nanoTime() < deadline) {
            var state = leader.machine().account().snapshot();
            if (nodes.stream().map(node -> node.replica(GROUP)).allMatch(node -> node.machine().failure() == null
                    && state.equals(node.machine().account().snapshot()))) {
                return;
            }
            poll();
            LockSupport.parkNanos(100_000);
        }
        throw new IllegalStateException("JRaft account replica divergence");
    }

    /**
     * Reads public native positions after startup; the leader term comes from its FSM.
     */
    @Override
    public SingleWriteReadiness.Snapshot readiness() {
        var replicas = nodes.stream().map(node -> node.replica(GROUP)).map(replica -> {
            var nativeNode = replica.node();
            return new SingleWriteReadiness.Replica(nativeNode.getNodeId().getPeerId().toString(),
                    nativeNode.getLeaderId().toString(), nativeNode.isLeader(), nativeNode.getLastLogIndex(),
                    nativeNode.getLastCommittedIndex(), nativeNode.getLastAppliedLogIndex(),
                    replica.machine().failure() == null);
        }).toList();
        return new SingleWriteReadiness.Snapshot(leader.machine().term(), replicas);
    }

    @Override
    public long committedIndex() {
        return leader.node().getLastCommittedIndex();
    }

    @Override
    public List<AccountStateMachine> machines() {
        return nodes.stream().map(node -> node.replica(GROUP).machine().account()).toList();
    }

    @Override
    public void close() {
        lane.close();
        RuntimeException failure = null;
        for (var node : nodes) {
            try {
                node.close();
            } catch (RuntimeException cleanup) {
                if (failure == null) {
                    failure = new IllegalStateException("JRaft account cleanup failed");
                }
                failure.addSuppressed(cleanup);
            }
        }
        if (failure != null) {
            throw failure;
        }
    }
}

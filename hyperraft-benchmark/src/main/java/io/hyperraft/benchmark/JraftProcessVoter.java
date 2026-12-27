package io.hyperraft.benchmark;

import com.alipay.sofa.jraft.Status;
import com.alipay.sofa.jraft.closure.ReadIndexClosure;
import com.alipay.sofa.jraft.entity.PeerId;
import io.hyperraft.benchmark.account.AccountModel.Request;
import io.hyperraft.benchmark.account.AccountModel.Result;
import io.hyperraft.benchmark.account.AccountStateMachine;
import io.hyperraft.core.identity.GroupId;

import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/**
 * Adapts a local JRaft account node to the three-process benchmark.
 */
final class JraftProcessVoter extends ProcessVoter {
    private final JraftAccountNode node;
    private final JraftAccountReplica replica;
    private JraftAccountLane lane;

    JraftProcessVoter(Path root, ProcessTopology topology, int payload) {
        var peers = topology.ports().stream().map(port -> new PeerId(ProcessTopology.HOST, port)).toList();
        node = new JraftAccountNode(root, peers.get(topology.local()), peers, groups(),
                MatrixAccountFleet.BALANCE, new AccountPayloadCodec(payload));
        replica = node.replica(GROUP);
    }

    @Override
    long leaderTerm() {
        return replica.node().isLeader() ? replica.machine().term() : 0;
    }

    @Override
    long committed() {
        return replica.node().getLastCommittedIndex();
    }

    @Override
    long applied() {
        return replica.node().getLastAppliedLogIndex();
    }

    @Override
    AccountStateMachine machine() {
        if (replica.machine().failure() != null) {
            throw new IllegalStateException("JRaft Apply failed");
        }
        return replica.machine().account();
    }

    @Override
    Map<String, Object> settings() {
        var raft = replica.node().getOptions().getRaftOptions();
        return Map.of("sync", raft.isSync(), "syncMeta", raft.isSyncMeta(),
                "maxEntriesSize", raft.getMaxEntriesSize(), "applyBatch", raft.getApplyBatch(),
                "pipeline", raft.isReplicatorPipeline(), "replicationPolicy", replica.replicationSettings());
    }

    @Override
    CompletableFuture<Long> barrier() {
        var result = new CompletableFuture<Long>();
        replica.node().readIndex(new byte[0], new ReadIndexClosure() {
            @Override
            public void run(Status status, long index, byte[] context) {
                if (status.isOk()) {
                    result.complete(index);
                } else {
                    result.completeExceptionally(new IllegalStateException("ReadIndex failed " + status));
                }
            }
        });
        return result;
    }

    @Override
    void openLane() {
        lane = new JraftAccountLane(replica, AccountComparisonTarget.Mode.NORMAL);
    }

    @Override
    public CompletableFuture<Result> submit(GroupId group, Request request, Duration timeout) {
        return lane.submit(request, timeout);
    }

    @Override
    public boolean poll() {
        return lane.poll();
    }

    @Override
    public void close() {
        try {
            if (lane != null) {
                lane.close();
            }
        } finally {
            node.close();
        }
    }
}

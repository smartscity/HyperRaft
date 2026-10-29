package io.hyperraft.benchmark;

import com.alipay.sofa.jraft.Node;
import com.alipay.sofa.jraft.RaftGroupService;
import com.alipay.sofa.jraft.conf.Configuration;
import com.alipay.sofa.jraft.entity.PeerId;
import com.alipay.sofa.jraft.option.NodeOptions;
import com.alipay.sofa.jraft.rpc.RpcServer;
import java.nio.file.Path;
import java.util.List;
import io.hyperraft.core.identity.GroupId;

/**
 * Assembles and owns one native JRaft replica using its node's shared listener.
 *
 * <p>Native protocol threads retain JRaft lifecycle. The cluster owns the shared
 * business RPC workers. Shutdown joins the node before its storage is removed.
 */
final class JraftBenchmarkReplica implements AutoCloseable {
    private final JraftCounterStateMachine machine = new JraftCounterStateMachine();
    private final RaftGroupService service;

    JraftBenchmarkReplica(Path root, PeerId peer, List<PeerId> peers, RpcServer rpc, GroupId groupId) {
        NodeOptions options = new NodeOptions();
        options.setFsm(machine);
        options.setInitialConf(new Configuration(peers));
        options.setElectionTimeoutMs(3000);
        options.setSnapshotIntervalSecs(0);
        options.setDisableCli(true);
        options.setLogUri(root.resolve("log").toString());
        options.setRaftMetaUri(root.resolve("meta").toString());
        options.setSnapshotUri(root.resolve("snapshot").toString());
        options.getRaftOptions().setSync(true);
        options.getRaftOptions().setSyncMeta(true);
        options.getRaftOptions().setDisruptorBufferSize(1024);
        options.setSharedTimerPool(true);
        options.setSharedElectionTimer(true);
        options.setSharedVoteTimer(true);
        options.setSharedStepDownTimer(true);
        options.setSharedSnapshotTimer(true);
        service = new RaftGroupService(groupId.value(), peer,
                options, rpc, true);
        try {
            service.start(false);
        } catch (RuntimeException failure) {
            try {
                close();
            } catch (RuntimeException cleanup) {
                failure.addSuppressed(cleanup);
            }
            throw failure;
        }
    }

    Node node() {
        return service.getRaftNode();
    }

    JraftCounterStateMachine machine() {
        return machine;
    }

    @Override
    public void close() {
        service.shutdown();
        try {
            service.join();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted joining JRaft replica", interrupted);
        }
    }
}

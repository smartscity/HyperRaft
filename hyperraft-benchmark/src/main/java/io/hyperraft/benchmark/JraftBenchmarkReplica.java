package io.hyperraft.benchmark;

import com.alipay.sofa.jraft.Node;
import com.alipay.sofa.jraft.RaftGroupService;
import com.alipay.sofa.jraft.conf.Configuration;
import com.alipay.sofa.jraft.entity.PeerId;
import com.alipay.sofa.jraft.option.NodeOptions;
import com.alipay.sofa.jraft.rpc.RaftRpcServerFactory;
import com.alipay.sofa.jraft.rpc.RpcServer;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.Executor;
import io.hyperraft.core.identity.GroupId;

/**
 * Assembles and owns one native JRaft replica and its loopback Bolt listener.
 *
 * <p>Native protocol threads retain JRaft lifecycle. The cluster owns the shared
 * business RPC workers. Shutdown joins the node before its storage is removed.
 */
final class JraftBenchmarkReplica implements AutoCloseable {
    private final JraftCounterStateMachine machine = new JraftCounterStateMachine();
    private final RpcServer rpc;
    private final RaftGroupService service;

    JraftBenchmarkReplica(Path root, PeerId peer, List<PeerId> peers, Executor requests) {
        this(root, peer, peers, requests, JraftBenchmarkCluster.GROUP);
    }

    JraftBenchmarkReplica(Path root, PeerId peer, List<PeerId> peers, Executor requests, GroupId groupId) {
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
        rpc = RaftRpcServerFactory.createRaftRpcServer(peer.getEndpoint());
        service = new RaftGroupService(groupId.value(), peer,
                options, rpc, true);
        try {
            Node node = service.start(false);
            rpc.registerProcessor(new JraftCounterRpc(node, requests));
            if (!rpc.init(null)) {
                throw new IllegalStateException("JRaft listener initialization failed");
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

    Node node() {
        return service.getRaftNode();
    }

    JraftCounterStateMachine machine() {
        return machine;
    }

    @Override
    public void close() {
        try {
            rpc.shutdown();
        } finally {
            service.shutdown();
            try {
                service.join();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("interrupted joining JRaft replica", interrupted);
            }
        }
    }
}

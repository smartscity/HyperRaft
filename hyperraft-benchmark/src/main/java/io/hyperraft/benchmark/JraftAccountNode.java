package io.hyperraft.benchmark;

import com.alipay.sofa.jraft.Node;
import com.alipay.sofa.jraft.RaftGroupService;
import com.alipay.sofa.jraft.conf.Configuration;
import com.alipay.sofa.jraft.entity.PeerId;
import com.alipay.sofa.jraft.entity.Task;
import com.alipay.sofa.jraft.option.NodeOptions;
import com.alipay.sofa.jraft.rpc.RaftRpcServerFactory;
import com.alipay.sofa.jraft.rpc.RpcServer;
import io.hyperraft.benchmark.account.AccountCodec;
import io.hyperraft.core.command.Command;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * Owns one native account replica, its listener and independent durable files.
 *
 * <p>The benchmark lifecycle thread starts and joins it. JRaft owns its native
 * workers; no application executor or per-Group worker is created here.
 */
final class JraftAccountNode implements AutoCloseable {
    private final JraftAccountStateMachine machine;
    private final AccountCodec codec = new AccountCodec();
    private final String diagnosticPath;
    private final RpcServer rpc;
    private final RaftGroupService service;

    JraftAccountNode(Path root, PeerId peer, List<PeerId> peers, long balance) {
        diagnosticPath = root.resolve("log").toString();
        machine = new JraftAccountStateMachine(balance, peer.toString());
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
        service = new RaftGroupService("group-1", peer, options, rpc, true);
        if (Boolean.getBoolean("hyperraft.diagnostics")) {
            io.hyperraft.benchmark.diagnostics.AccountStageTrace.register(diagnosticPath, peer.toString());
        }
        try {
            if (!rpc.init(null)) {
                throw new IllegalStateException("JRaft account listener failed");
            }
            service.start(false);
        } catch (RuntimeException failure) {
            close();
            throw failure;
        }
    }

    Node node() {
        return service.getRaftNode();
    }

    JraftAccountStateMachine machine() {
        return machine;
    }

    <R> CompletableFuture<R> append(Command<R> command, long term) {
        var completion = new JraftAccountStateMachine.Completion();
        Task task = new Task();
        task.setData(ByteBuffer.wrap(codec.encode(command)));
        task.setExpectedTerm(term);
        task.setDone(completion);
        node().apply(task);
        return completion.result.thenApply(bytes -> codec.decodeResult(command, bytes));
    }

    @Override
    public void close() {
        try {
            service.shutdown();
            service.join();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("JRaft account shutdown interrupted", interrupted);
        } finally {
            rpc.shutdown();
            io.hyperraft.benchmark.diagnostics.AccountStageTrace.unregister(diagnosticPath);
        }
    }
}

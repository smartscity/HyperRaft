package io.hyperraft.benchmark;

import com.alipay.sofa.jraft.Node;
import com.alipay.sofa.jraft.RaftGroupService;
import com.alipay.sofa.jraft.conf.Configuration;
import com.alipay.sofa.jraft.entity.PeerId;
import com.alipay.sofa.jraft.entity.Task;
import com.alipay.sofa.jraft.option.NodeOptions;
import com.alipay.sofa.jraft.rpc.RpcServer;
import io.hyperraft.transport.codec.CommandCodec;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.command.Command;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * Owns one native account Group service, FSM and independent durable files.
 *
 * <p>The benchmark lifecycle thread starts and joins it. JRaft owns its native
 * workers; its enclosing node owns the shared listener and closes it separately.
 */
final class JraftAccountReplica implements AutoCloseable {
    private final JraftAccountStateMachine machine;
    private final CommandCodec codec;
    private final String diagnosticPath;
    private final RaftGroupService service;

    JraftAccountReplica(Path root, PeerId peer, List<PeerId> peers, long balance,
                        GroupId group, RpcServer rpc, CommandCodec codec) {
        this.codec = codec;
        diagnosticPath = root.resolve("log").toString();
        machine = new JraftAccountStateMachine(balance, peer.toString(), codec);
        NodeOptions options = new NodeOptions();
        options.setFsm(machine);
        options.setInitialConf(new Configuration(peers));
        options.setElectionTimeoutMs(3000);
        options.setSnapshotIntervalSecs(0);
        options.setDisableCli(true);
        options.setLogUri(root.resolve("log").toString());
        options.setRaftMetaUri(root.resolve("meta").toString());
        options.setSnapshotUri(root.resolve("snapshot").toString());
        if (Boolean.getBoolean("benchmark.alignJraft")) {
            options.getRaftOptions().setReplicatorPipeline(true);
            options.getRaftOptions().setMaxReplicatorInflightMsgs(Integer.getInteger("benchmark.replication.requests", 1));
            options.getRaftOptions().setMaxEntriesSize(Integer.getInteger("benchmark.append.entries", 32));
            options.getRaftOptions().setMaxByteCountPerRpc(49152);
            options.getRaftOptions().setApplyBatch(32);
        }
        options.getRaftOptions().setSync(true);
        options.getRaftOptions().setSyncMeta(true);
        options.getRaftOptions().setDisruptorBufferSize(
                Boolean.getBoolean("benchmark.alignJraft") ? 4096 : 1024);
        options.setSharedTimerPool(true);
        options.setSharedElectionTimer(true);
        options.setSharedVoteTimer(true);
        options.setSharedStepDownTimer(true);
        options.setSharedSnapshotTimer(true);
        service = new RaftGroupService(group.value(), peer, options, rpc, true);
        if (Boolean.getBoolean("hyperraft.diagnostics")) {
            io.hyperraft.benchmark.diagnostics.AccountStageTrace.register(diagnosticPath, peer.toString());
        }
        try {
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
            io.hyperraft.benchmark.diagnostics.AccountStageTrace.unregister(diagnosticPath);
        }
    }
}

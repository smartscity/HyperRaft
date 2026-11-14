package io.hyperraft.server.write;

import io.hyperraft.consensus.leadership.ReplicaRole;
import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.runtime.replica.ReplicaView;
import io.hyperraft.runtime.state.ApplyCoordinator;
import io.hyperraft.runtime.state.ApplyStatus;
import io.hyperraft.runtime.state.ApplyView;
import io.hyperraft.runtime.state.WriteApplication;
import io.hyperraft.storage.log.FileLogStorage;
import io.hyperraft.transport.rpc.WriteRequest;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/**
 * Uses the real local result ledger without starting a State worker.
 * Publication tests exercise invalidation, not simulated successful business Apply.
 */
final class WriteReceiptFixture implements AutoCloseable {
    static final GroupId GROUP = new GroupId("receipt");
    static final NodeId NODE = new NodeId("local");
    final FileLogStorage log;
    final ApplyCoordinator apply;

    WriteReceiptFixture(Path directory) {
        this(directory, entry -> {});
    }

    WriteReceiptFixture(Path directory,
                        io.hyperraft.runtime.state.CommittedEntryApplier applier) {
        log = new FileLogStorage(directory, NODE, GROUP);
        apply = new ApplyCoordinator(Map.of(GROUP, log), Map.of(GROUP, applier), 1);
    }

    WriteApplication reserve() {
        return apply.reserveWrite(GROUP, Long.MAX_VALUE, () -> true);
    }

    WriteReceipt receipt(WriteApplication application, CompletableFuture<LogEntry> append) {
        return receipt(application, append, (endpoint, response, elapsed) -> {});
    }

    WriteReceipt receipt(WriteApplication application, CompletableFuture<LogEntry> append,
                         WriteOutcomeSink sink) {
        return new WriteReceipt(request(), 1, System.nanoTime(), Long.MAX_VALUE,
                application, () -> append, sink);
    }

    static WriteRequest request() {
        return new WriteRequest(1, new ClusterId("test"), GROUP,
                new Endpoint("localhost", 23111), new byte[] {1});
    }

    static ReplicaView leader() {
        return view(ReplicaRole.LEADER, 1, true);
    }

    static ReplicaView view(ReplicaRole role, long term, boolean running) {
        return new ReplicaView(NODE, GROUP, role, term, NODE, NODE,
                0, 0, 0, 0, running, null);
    }

    static ApplyView state() {
        return state(ApplyStatus.RUNNING);
    }

    static ApplyView state(ApplyStatus status) {
        return new ApplyView(GROUP, 0, 0, 0, status, 0, null, false, 0);
    }

    void publishInvalidation() {
        apply.invalidateWrites(GROUP);
    }

    @Override
    public void close() {
        apply.close();
        log.close();
    }
}

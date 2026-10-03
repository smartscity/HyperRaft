package io.hyperraft.server.write;

import io.hyperraft.consensus.leadership.ReplicaRole;
import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.runtime.replica.ReplicaRuntime;
import io.hyperraft.runtime.state.ApplyCoordinator;
import io.hyperraft.runtime.state.ApplyStatus;
import io.hyperraft.transport.rpc.WriteRequest;
import io.hyperraft.transport.rpc.WriteResponse;
import io.hyperraft.transport.rpc.WriteStatus;

import java.util.function.BiConsumer;

/**
 * One Group's write admission and receipts; no cross-Group state or scheduling.
 */
final class GroupWrites {
    private final ReplicaRuntime replica;
    private final ApplyCoordinator apply;
    private final PendingWrites pending;
    private final long timeoutNanos;

    GroupWrites(ReplicaRuntime replica, ApplyCoordinator apply, int capacity, long timeoutNanos) {
        this.replica = replica;
        this.apply = apply;
        this.pending = new PendingWrites(capacity);
        this.timeoutNanos = timeoutNanos;
    }

    void accept(WriteRequest request, BiConsumer<Endpoint, WriteResponse> responses) {
        var view = replica.view();
        if (view.role() != ReplicaRole.LEADER || !view.running()) {
            responses.accept(
                    request.replyEndpoint(),
                    WriteResponse.failure(
                            request.requestId(), WriteStatus.NOT_LEADER, view.leaderId()));
            return;
        }
        if (apply.view(request.groupId()).status() == ApplyStatus.APPLY_FAILED) {
            reject(request, WriteStatus.APPLY_FAILED, responses);
            return;
        }
        if (!pending.admit(
                () ->
                        new WriteReceipt(
                                request,
                                view.currentTerm(),
                                System.nanoTime() + timeoutNanos,
                                () -> replica.append(request.commandPayload())))) {
            reject(request, WriteStatus.BACKPRESSURE, responses);
        }
    }

    void poll(GroupId group, long now, BiConsumer<Endpoint, WriteResponse> responses) {
        pending.poll(replica.view(), apply.view(group), now, responses);
    }

    void stop(BiConsumer<Endpoint, WriteResponse> responses) {
        pending.stop(responses);
    }

    int size() {
        return pending.size();
    }

    private void reject(
            WriteRequest request,
            WriteStatus status,
            BiConsumer<Endpoint, WriteResponse> responses) {
        responses.accept(
                request.replyEndpoint(), WriteResponse.failure(request.requestId(), status, null));
    }
}

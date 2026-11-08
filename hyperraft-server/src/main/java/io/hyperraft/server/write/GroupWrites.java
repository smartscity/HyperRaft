package io.hyperraft.server.write;

import io.hyperraft.consensus.leadership.ReplicaRole;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.runtime.replica.ReplicaRuntime;
import io.hyperraft.runtime.state.ApplyCoordinator;
import io.hyperraft.runtime.state.ApplyStatus;
import io.hyperraft.transport.rpc.WriteRequest;
import io.hyperraft.transport.rpc.WriteResponse;
import io.hyperraft.transport.rpc.WriteStatus;
import io.hyperraft.observability.metric.QueueSlot;
import io.hyperraft.observability.metric.ClientObservation;


/**
 * One Group's write admission and receipts; no cross-Group state or scheduling.
 */
final class GroupWrites implements AutoCloseable {
    private final ReplicaRuntime replica;
    private final ApplyCoordinator apply;
    private final PendingWrites pending;
    private final long timeoutNanos;

    GroupWrites(ReplicaRuntime replica, ApplyCoordinator apply, int capacity,
                long timeoutNanos, QueueSlot observation,
                ClientObservation clients, Runnable wake) {
        this.replica = replica;
        this.apply = apply;
        this.pending = new PendingWrites(capacity, observation, clients, wake);
        this.timeoutNanos = timeoutNanos;
    }

    void accept(WriteRequest request, WriteOutcomeSink responses) {
        accept(request, responses, -1, timeoutNanos);
    }

    void accept(WriteRequest request, WriteOutcomeSink responses, long expectedTerm,
                long timeout) {
        long started = System.nanoTime();
        var view = replica.view();
        try (var span = io.hyperraft.observability.DiagnosticSpan.start(
                "SERVER_RECEIVE", view.nodeId().value(), request.groupId().value(),
                request.requestId(), 0)) {
            // The point is after RPC decode, before admission and append queueing.
        }
        if (view.role() != ReplicaRole.LEADER || !view.running()
                || (expectedTerm >= 0 && view.currentTerm() != expectedTerm)) {
            responses.accept(
                    request.replyEndpoint(),
                    WriteResponse.failure(
                            request.requestId(), WriteStatus.NOT_LEADER, view.leaderId()),
                    System.nanoTime() - started);
            return;
        }
        if (apply.view(request.groupId()).status() == ApplyStatus.APPLY_FAILED) {
            reject(request, WriteStatus.APPLY_FAILED, responses);
            return;
        }
        try {
            if (!pending.admit(() -> receipt(request, view.currentTerm(), started, timeout, expectedTerm, responses))) {
                reject(request, WriteStatus.BACKPRESSURE, responses);
            }
        } catch (io.hyperraft.runtime.failure.RuntimeFailure failure) {
            reject(request, WriteStatus.BACKPRESSURE, responses);
        }
    }

    private WriteReceipt receipt(WriteRequest request, long term, long started,
                                 long timeout, long expectedTerm, WriteOutcomeSink responses) {
        long deadline = Math.addExact(started, timeout);
        io.hyperraft.runtime.state.WriteApplication waiting;
        try (var span = io.hyperraft.observability.DiagnosticSpan.start(
                "WRITE_RESULT_RESERVE", "", request.groupId().value(), request.requestId(), 0)) {
            waiting = apply.reserveWrite(request.groupId(), deadline, () -> {
                var current = replica.view();
                return current.running() && current.role() == ReplicaRole.LEADER && current.currentTerm() == term;
            });
        }
        try {
            return new WriteReceipt(request, term, started, deadline, waiting,
                    () -> expectedTerm < 0
                            ? replica.append(request.commandPayload(), waiting)
                            : replica.append(request.commandPayload(), waiting, expectedTerm), responses);
        } catch (RuntimeException failure) {
            waiting.close();
            throw failure;
        }
    }

    long drain(GroupId group, long now, java.util.List<Runnable> deliveries) {
        return pending.drain(replica::view, () -> apply.view(group), now, deliveries);
    }

    void stop(java.util.List<Runnable> deliveries) {
        pending.stop(deliveries);
    }

    int size() {
        return pending.size();
    }

    @Override
    public void close() {
        pending.close();
    }

    private void reject(
            WriteRequest request,
            WriteStatus status,
            WriteOutcomeSink responses) {
        responses.accept(
                request.replyEndpoint(), WriteResponse.failure(request.requestId(), status, null),
                0);
    }
}

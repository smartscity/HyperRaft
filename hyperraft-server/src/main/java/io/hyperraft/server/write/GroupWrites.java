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
    private final GroupId groupId;
    private final ReplicaRuntime replica;
    private final ApplyCoordinator apply;
    private final PendingWrites pending;
    private final long timeoutNanos;
    private boolean accepting = true;

    GroupWrites(GroupId groupId, ReplicaRuntime replica, ApplyCoordinator apply, int capacity,
                long timeoutNanos, QueueSlot observation,
                ClientObservation clients, java.util.function.Consumer<GroupWrites> wake) {
        this.groupId = groupId;
        this.replica = replica;
        this.apply = apply;
        this.pending = new PendingWrites(capacity, observation, clients, () -> wake.accept(this));
        this.timeoutNanos = timeoutNanos;
    }

    void accept(WriteRequest request, WriteOutcomeSink responses,
                java.util.List<Runnable> rejected) {
        accept(request, responses, -1, timeoutNanos, rejected);
    }

    void accept(WriteRequest request, WriteOutcomeSink responses, long expectedTerm,
                long timeout, java.util.List<Runnable> rejected) {
        if (!accepting) {
            reject(request, WriteStatus.NOT_LEADER, responses, rejected);
            return;
        }
        long started = System.nanoTime();
        var view = replica.view();
        try (var span = io.hyperraft.observability.DiagnosticSpan.start(
                "SERVER_RECEIVE", view.nodeId().value(), request.groupId().value(),
                request.requestId(), 0)) {
            // The point is after RPC decode, before admission and append queueing.
        }
        if (view.role() != ReplicaRole.LEADER || !view.running()
                || (expectedTerm >= 0 && view.currentTerm() != expectedTerm)) {
            WriteResponse response = WriteResponse.failure(
                    request.requestId(), WriteStatus.NOT_LEADER, view.leaderId());
            long elapsed = System.nanoTime() - started;
            rejected.add(() -> responses.accept(request.replyEndpoint(), response, elapsed));
            return;
        }
        if (apply.view(request.groupId()).status() == ApplyStatus.APPLY_FAILED) {
            reject(request, WriteStatus.APPLY_FAILED, responses, rejected);
            return;
        }
        try {
            if (!pending.admit(
                    () -> receipt(request, view.currentTerm(), started, timeout, expectedTerm, responses),
                    replica::view, () -> apply.view(groupId))) {
                reject(request, WriteStatus.BACKPRESSURE, responses, rejected);
            }
        } catch (WriteRegistrationFailure failure) {
            System.getLogger(GroupWrites.class.getName()).log(
                    System.Logger.Level.WARNING,
                    "Write completion registration failed after append attempt", failure);
            reject(request, WriteStatus.UNKNOWN_OUTCOME, responses, rejected);
        } catch (io.hyperraft.runtime.failure.RuntimeFailure failure) {
            reject(request, WriteStatus.BACKPRESSURE, responses, rejected);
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
        } catch (RuntimeException | Error failure) {
            try {
                waiting.close();
            } catch (RuntimeException | Error cleanup) {
                if (cleanup != failure) {
                    failure.addSuppressed(cleanup);
                }
            }
            throw failure;
        }
    }

    int drain(long now, java.util.List<Runnable> deliveries, int budget) {
        return pending.drain(replica::view, () -> apply.view(groupId), now, deliveries, budget);
    }

    GroupId groupId() {
        return groupId;
    }

    void unhost() {
        accepting = false;
    }

    long nextDeadline() {
        return pending.nextDeadline();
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
            WriteOutcomeSink responses,
            java.util.List<Runnable> rejected) {
        WriteResponse response = WriteResponse.failure(request.requestId(), status, null);
        rejected.add(() -> responses.accept(request.replyEndpoint(), response, 0));
    }
}

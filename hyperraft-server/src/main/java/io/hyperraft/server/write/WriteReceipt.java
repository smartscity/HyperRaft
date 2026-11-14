package io.hyperraft.server.write;

import io.hyperraft.consensus.leadership.ReplicaRole;
import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.runtime.failure.RuntimeFailure;
import io.hyperraft.runtime.replica.ReplicaView;
import io.hyperraft.runtime.state.ApplyStatus;
import io.hyperraft.runtime.state.ApplyView;
import io.hyperraft.transport.rpc.WriteRequest;
import io.hyperraft.transport.rpc.WriteResponse;
import io.hyperraft.transport.rpc.WriteStatus;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Supplier;

/**
 * A Leader-term-scoped receipt: local durability alone cannot produce client
 * success.
 */
final class WriteReceipt implements AutoCloseable {
    private final io.hyperraft.runtime.state.WriteApplication application;
    private final WriteRequest request;
    private final WriteOutcomeSink responses;
    private WriteNotice notice;
    private final long term;
    private final long deadlineNanos;
    private final long startedNanos;
    private final CompletableFuture<LogEntry> append;

    WriteReceipt(WriteRequest request, long term, long startedNanos,
            long deadlineNanos, io.hyperraft.runtime.state.WriteApplication application,
            Supplier<CompletableFuture<LogEntry>> append, WriteOutcomeSink responses) {
        this.request = request;
        this.responses = responses;
        this.term = term;
        this.startedNanos = startedNanos;
        this.deadlineNanos = deadlineNanos;
        this.application = application;
        this.append = start(append);
    }

    /**
     * Installs infrastructure notifications before inspecting the current fence.
     *
     * <p>The suppliers are evaluated after subscription so an earlier invalidation
     * cannot be missed. Successful append alone does not make a result ready.
     */
    void subscribe(java.util.Queue<WriteReceipt> ready, Runnable wake,
                   Supplier<ReplicaView> replica, Supplier<ApplyView> state) {
        notice = new WriteNotice(this, ready, wake);
        application.onCompletion(notice::signal);
        append.whenComplete((entry, failure) -> {
            if (failure != null || application.completionPublished()) {
                notice.signal();
            }
        });
        ReplicaView current = replica.get();
        ApplyView applied = state.get();
        if (current.role() != ReplicaRole.LEADER || current.currentTerm() != term
                || !current.running() || applied.status() == ApplyStatus.APPLY_FAILED) {
            notice.signal();
        }
    }

    void consumed() {
        notice.consumed();
    }

    long deadline() {
        return deadlineNanos;
    }

    /**
     * Associates opt-in retirement diagnostics with this receipt's identity.
     * No payload, progress read or completion decision is performed here.
     */
    io.hyperraft.observability.DiagnosticSpan observe(String operation) {
        return io.hyperraft.observability.DiagnosticSpan.start(
                operation, "", request.groupId().value(), request.requestId(), 0);
    }

    Runnable delivery(WriteResponse response, long now) {
        long elapsed = elapsed(now);
        return () -> {
            try (var span = io.hyperraft.observability.DiagnosticSpan.start(
                    "WRITE_RESULT_DELIVER", response.leaderHint() == null ? "" : response.leaderHint().value(),
                    request.groupId().value(), request.requestId(), response.logIndex())) {
                responses.accept(replyEndpoint(), response, elapsed);
            }
        };
    }

    @Override
    public void close() {
        try {
            application.close();
        } catch (RuntimeException | Error failure) {
            try {
                closeNotice();
            } catch (RuntimeException | Error cleanup) {
                if (cleanup != failure) {
                    failure.addSuppressed(cleanup);
                }
            }
            throw failure;
        }
        closeNotice();
    }

    private void closeNotice() {
        if (notice != null) {
            notice.close();
        }
    }

    private CompletableFuture<LogEntry> start(Supplier<CompletableFuture<LogEntry>> operation) {
        try {
            return operation.get();
        } catch (RuntimeException failure) {
            return CompletableFuture.failedFuture(failure);
        }
    }

    WriteResponse outcome(ReplicaView replica, ApplyView state, long now) {
        if (append.isDone()) {
            LogEntry entry;
            try {
                entry = append.join();
            } catch (CompletionException failure) {
                return WriteResponse.failure(request.requestId(), status(failure.getCause()),
                        replica.leaderId());
            }
            if (application.completionPublished() && state.appliedIndex() >= entry.index() && replica.role() == ReplicaRole.LEADER
                    && replica.currentTerm() == term && replica.running() && now < deadlineNanos) {
                if (application.state() == io.hyperraft.runtime.state.WriteApplication.State.ENCODE_FAILED) {
                    return WriteResponse.failure(request.requestId(), WriteStatus.RESULT_ENCODE_FAILED,
                            replica.leaderId());
                }
                if (application.state() == io.hyperraft.runtime.state.WriteApplication.State.READY) {
                    io.hyperraft.observability.WriteTimeline.record(replica.nodeId().value(),
                            request.groupId().value(), io.hyperraft.observability.WriteTimeline.Stage.RESPONSE,
                            entry.index(), entry.index(), 1, 0, now - startedNanos);
                    try (var span = io.hyperraft.observability.DiagnosticSpan.start(
                            "SERVER_RESPONSE", replica.nodeId().value(), request.groupId().value(),
                            request.requestId(), entry.index())) {
                        // Binds the existing RPC ID to its committed/applied log index.
                    }
                    return new WriteResponse(request.requestId(), WriteStatus.SUCCESS,
                            replica.nodeId(), entry.index(), entry.term(), application.bytes());
                }
            }
        }
        if (state.status() == ApplyStatus.APPLY_FAILED) {
            return WriteResponse.failure(request.requestId(), WriteStatus.APPLY_FAILED,
                    replica.leaderId());
        }
        if (replica.role() != ReplicaRole.LEADER || replica.currentTerm() != term
                || !replica.running() || now >= deadlineNanos) {
            return WriteResponse.failure(request.requestId(), WriteStatus.UNKNOWN_OUTCOME,
                    replica.leaderId());
        }
        return null;
    }

    WriteResponse stopped() {
        return WriteResponse.failure(request.requestId(), WriteStatus.UNKNOWN_OUTCOME, null);
    }

    Endpoint replyEndpoint() {
        return request.replyEndpoint();
    }

    long elapsed(long now) {
        return Math.max(0, now - startedNanos);
    }

    private WriteStatus status(Throwable cause) {
        if (!(cause instanceof RuntimeFailure failure)) {
            return WriteStatus.UNKNOWN_OUTCOME;
        }
        return switch (failure.reason()) {
            case NOT_LEADER -> WriteStatus.NOT_LEADER;
            case APPLY_FAILED -> WriteStatus.APPLY_FAILED;
            case BACKPRESSURE -> WriteStatus.BACKPRESSURE;
            case SERVER_STOPPED -> WriteStatus.SERVER_STOPPED;
            default -> WriteStatus.UNKNOWN_OUTCOME;
        };
    }
}

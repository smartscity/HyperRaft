package io.hyperraft.server.query;

import io.hyperraft.consensus.leadership.ReplicaRole;
import io.hyperraft.core.query.ReadConsistency;
import io.hyperraft.runtime.failure.RuntimeFailure;
import io.hyperraft.runtime.replica.ReplicaRuntime;
import io.hyperraft.runtime.replica.ReplicaView;
import io.hyperraft.runtime.state.ApplyCoordinator;
import io.hyperraft.runtime.state.ApplyStatus;
import io.hyperraft.runtime.state.ApplyView;
import io.hyperraft.transport.rpc.QueryRequest;
import io.hyperraft.transport.rpc.QueryResponse;
import io.hyperraft.transport.rpc.QueryStatus;
import io.hyperraft.observability.metric.ReadIndexObservation;

import lombok.RequiredArgsConstructor;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.RejectedExecutionException;

/**
 * A read's term-scoped barrier and execution lifecycle. Only the RPC poller
 * advances stages.
 */
final class QueryProcess {
    private final QueryRequest request;
    private final long term;
    private final long startedNanos;
    private final long deadlineNanos;
    private final ApplyCoordinator apply;
    private final QueryInvocation invocation;
    private final ReadIndexObservation readObservation;
    private final QueryExecution execution = new QueryExecution();
    private Stage stage;
    private boolean responded;

    QueryProcess(
            QueryRequest request,
            ReplicaRuntime replica,
            ApplyCoordinator apply,
            QueryInvocation invocation,
            long timeoutNanos) {
        this(request, replica, apply, invocation, timeoutNanos,
                ReadIndexObservation.disabled());
    }

    QueryProcess(
            QueryRequest request,
            ReplicaRuntime replica,
            ApplyCoordinator apply,
            QueryInvocation invocation,
            long timeoutNanos,
            ReadIndexObservation readObservation) {
        this.request = request;
        this.term = replica.view().currentTerm();
        this.startedNanos = System.nanoTime();
        long budget = Math.min(request.timeoutNanos(), timeoutNanos);
        this.deadlineNanos =
                startedNanos + budget < startedNanos ? Long.MAX_VALUE : startedNanos + budget;
        this.apply = apply;
        this.invocation = invocation;
        this.readObservation = readObservation;
        stage =
                request.consistency() == ReadConsistency.LOCAL
                        ? enqueue()
                        : new WaitingReadIndex(replica.readIndex(deadlineNanos));
    }

    QueryResponse poll(ReplicaView replica, ApplyView state, long now) {
        if (responded) {
            return null;
        }
        if (now >= deadlineNanos) {
            return failure(QueryStatus.TIMEOUT, replica);
        }
        if (!replica.running()) {
            return failure(QueryStatus.SERVER_STOPPED, replica);
        }
        if (state.status() != ApplyStatus.RUNNING) {
            return failure(QueryStatus.APPLY_FAILED, replica);
        }
        if (request.consistency() == ReadConsistency.LINEARIZABLE
                && (replica.role() != ReplicaRole.LEADER || replica.currentTerm() != term)) {
            return failure(QueryStatus.LEADERSHIP_CHANGED, replica);
        }
        return stage.poll(replica, state);
    }

    void responded() {
        responded = true;
        stage.cancel();
    }

    boolean removable() {
        return responded && !execution.running();
    }

    boolean hasResponded() {
        return responded;
    }

    QueryRequest request() {
        return request;
    }

    long elapsed(long now) {
        return Math.max(0, now - startedNanos);
    }

    QueryProcessView view(long now) {
        return new QueryProcessView(
                request.groupId(),
                request.requestId(),
                request.consistency(),
                stage.name(),
                execution.queryType(),
                now - startedNanos);
    }

    private Stage enqueue() {
        return new Executing(
                apply.query(
                        request.groupId(),
                        () ->
                                execution.run(
                                        () ->
                                                invocation.execute(
                                                        request, execution, deadlineNanos)),
                        deadlineNanos));
    }

    private QueryResponse failure(QueryStatus status, ReplicaView replica) {
        return QueryResponse.failure(request.requestId(), status, replica.leaderId());
    }

    private interface Stage {
        QueryResponse poll(ReplicaView replica, ApplyView state);

        String name();

        default void cancel() {}
    }

    @RequiredArgsConstructor
    private final class WaitingReadIndex implements Stage {
        private final CompletableFuture<Long> index;

        @Override
        public QueryResponse poll(ReplicaView replica, ApplyView state) {
            if (!index.isDone()) {
                return null;
            }
            try {
                stage = new WaitingApply(index.join(), readObservation.applyWaitStarted());
                return stage.poll(replica, state);
            } catch (CompletionException failure) {
                return failure(indexFailure(failure.getCause()), replica);
            }
        }

        @Override
        public String name() {
            return "WAITING_READ_INDEX";
        }

        @Override
        public void cancel() {
            index.cancel(false);
        }
    }

    @RequiredArgsConstructor
    private final class WaitingApply implements Stage {
        private final long barrier;
        private final ReadIndexObservation.ApplyWait wait;

        @Override
        public QueryResponse poll(ReplicaView replica, ApplyView state) {
            if (state.appliedIndex() >= barrier) {
                wait.completed();
                stage = enqueue();
                return stage.poll(replica, state);
            }
            return null;
        }

        @Override
        public String name() {
            return "WAITING_APPLY";
        }
    }

    @RequiredArgsConstructor
    private final class Executing implements Stage {
        private final CompletableFuture<byte[]> result;

        @Override
        public QueryResponse poll(ReplicaView replica, ApplyView state) {
            if (!result.isDone()) {
                return null;
            }
            try {
                return new QueryResponse(
                        request.requestId(),
                        QueryStatus.SUCCESS,
                        replica.leaderId(),
                        result.join());
            } catch (CompletionException failure) {
                Throwable cause = failure.getCause();
                QueryStatus status =
                        cause instanceof QueryExecutionFailure query
                                ? query.status()
                                : stateFailure(cause);
                return failure(status, replica);
            }
        }

        @Override
        public String name() {
            return execution.stage();
        }

        @Override
        public void cancel() {
            if (!result.isDone()) {
                execution.cancel();
                result.cancel(false);
            }
        }
    }

    private static QueryStatus indexFailure(Throwable cause) {
        if (!(cause instanceof RuntimeFailure failure)) {
            return QueryStatus.TIMEOUT;
        }
        return switch (failure.reason()) {
            case NOT_LEADER -> QueryStatus.NOT_LEADER;
            case LEADERSHIP_CHANGED -> QueryStatus.LEADERSHIP_CHANGED;
            case BACKPRESSURE -> QueryStatus.BACKPRESSURE;
            case SERVER_STOPPED -> QueryStatus.SERVER_STOPPED;
            default -> QueryStatus.TIMEOUT;
        };
    }

    private static QueryStatus stateFailure(Throwable cause) {
        if (cause instanceof RejectedExecutionException) {
            return QueryStatus.BACKPRESSURE;
        }
        if (!(cause instanceof RuntimeFailure failure)) {
            return QueryStatus.QUERY_FAILED;
        }
        return switch (failure.reason()) {
            case APPLY_FAILED -> QueryStatus.APPLY_FAILED;
            case SERVER_STOPPED -> QueryStatus.SERVER_STOPPED;
            case TIMEOUT -> QueryStatus.TIMEOUT;
            default -> QueryStatus.QUERY_FAILED;
        };
    }
}

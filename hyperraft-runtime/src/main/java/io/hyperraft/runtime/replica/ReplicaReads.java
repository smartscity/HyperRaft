package io.hyperraft.runtime.replica;

import io.hyperraft.consensus.leadership.ReplicaRole;
import io.hyperraft.observability.metric.ReadIndexObservation;
import io.hyperraft.observability.metric.ReadIndexObservation.Outcome;
import io.hyperraft.observability.metric.QueueSlot;
import io.hyperraft.core.protocol.ReplicationResult;
import io.hyperraft.runtime.failure.RuntimeFailure;
import io.hyperraft.runtime.failure.RuntimeFailure.Reason;
import io.hyperraft.runtime.replica.election.ReplicaElection;
import io.hyperraft.runtime.replica.readindex.ReadIndexCoordinator;
import io.hyperraft.storage.log.LogStorage;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Semaphore;

/**
 * Owns read admission credits from enqueue through ReadIndex completion or
 * invalidation.
 */
final class ReplicaReads {
    private record Request(long deadline, CompletableFuture<Long> result) {}

    private final ReadIndexCoordinator index;
    private final ReplicaDiagnostics diagnostics;
    private final ReplicaLifecycle lifecycle;
    private final ArrayBlockingQueue<Request> requests;
    private final Semaphore credits;
    private final int capacity;
    private final ReadIndexObservation observation;
    private final QueueSlot queue;
    private CompletionBatch admissionWake;

    ReplicaReads(
            ReadIndexCoordinator index,
            int capacity,
            ReplicaDiagnostics diagnostics,
            ReplicaLifecycle lifecycle) {
        this(index, capacity, diagnostics, lifecycle, ReadIndexObservation.disabled());
    }

    ReplicaReads(
            ReadIndexCoordinator index,
            int capacity,
            ReplicaDiagnostics diagnostics,
            ReplicaLifecycle lifecycle,
            ReadIndexObservation observation) {
        this(index, capacity, diagnostics, lifecycle, observation, QueueSlot.DISABLED);
    }

    ReplicaReads(
            ReadIndexCoordinator index,
            int capacity,
            ReplicaDiagnostics diagnostics,
            ReplicaLifecycle lifecycle,
            ReadIndexObservation observation,
            QueueSlot queue) {
        this.index = index;
        this.diagnostics = diagnostics;
        this.lifecycle = lifecycle;
        this.observation = observation;
        this.queue = queue;
        requests = new ArrayBlockingQueue<>(capacity);
        this.capacity = capacity;
        credits = new Semaphore(capacity);
    }

    synchronized CompletableFuture<Long> admit(long deadline) {
        CompletableFuture<Long> result = new CompletableFuture<>();
        if (!lifecycle.running()) {
            fail(result, Reason.SERVER_STOPPED);
            observation.rejected(Outcome.FAILURE);
        } else if (diagnostics.view().role() != ReplicaRole.LEADER) {
            fail(result, Reason.NOT_LEADER);
            observation.rejected(Outcome.NOT_LEADER);
        } else if (System.nanoTime() >= deadline) {
            fail(result, Reason.TIMEOUT);
            observation.rejected(Outcome.TIMEOUT);
        } else if (!credits.tryAcquire()) {
            reject(result);
        } else {
            if (!requests.offer(new Request(deadline, result))) {
                credits.release();
                reject(result);
            } else {
                if (admissionWake != null) {
                    admissionWake.signal();
                    admissionWake = null;
                }
                queue.admitted();
                observation.accepted();
                result.whenComplete((ignored, failure) -> {
                    credits.release();
                    observation.completed(outcome(result, failure));
                });
            }
        }
        return result;
    }

    /**
     * Register only after every admitted round has returned its credit.
     * Admission and registration share this monitor. The producer never
     * runs a read round or interprets a storage result.
     */
    synchronized boolean armPublication(CompletionBatch events) {
        if (!quiescent() || !lifecycle.running()) {
            return false;
        }
        admissionWake = events;
        return true;
    }

    /**
     * Credits also cover requests transferred to a read round.
     */
    boolean quiescent() {
        return credits.availablePermits() == capacity && requests.isEmpty();
    }

    boolean tick(long now, ReplicaElection election, LogStorage log) {
        long commit = log.commitIndex();
        boolean currentTermCommitted = log.term(commit) == election.currentTerm();
        diagnostics.committed(election.currentTerm(), commit, currentTermCommitted);
        return index.tick(
                now,
                election.currentTerm(),
                election.role() == ReplicaRole.LEADER,
                currentTermCommitted,
                commit);
    }

    boolean admitNext(long now, ReplicaElection election) {
        Request request = requests.poll();
        if (request == null) {
            return false;
        }
        queue.drained();
        index.admit(
                election.currentTerm(),
                election.role() == ReplicaRole.LEADER,
                request.deadline(),
                request.result(),
                now);
        return true;
    }

    boolean onResult(PeerRequest<ReplicationResult> reply, long term, long committed) {
        return index.onReplicationResult(
                reply.source(), reply.id(), reply.payload(), term, committed);
    }

    void invalidate(Reason reason) {
        index.invalidate(reason);
    }

    synchronized void stop(Throwable cause) {
        admissionWake = null;
        index.invalidate(Reason.SERVER_STOPPED);
        Request request;
        while ((request = requests.poll()) != null) {
            queue.drained();
            request.result().completeExceptionally(cause);
        }
    }

    private void reject(CompletableFuture<Long> result) {
        fail(result, Reason.BACKPRESSURE);
        queue.rejected();
        observation.rejected(Outcome.BACKPRESSURE);
    }

    private static Outcome outcome(CompletableFuture<Long> result, Throwable failure) {
        if (result.isCancelled()) {
            return Outcome.CANCELLED;
        }
        if (failure == null) {
            return Outcome.SUCCESS;
        }
        Throwable cause = failure instanceof java.util.concurrent.CompletionException
                ? failure.getCause() : failure;
        if (cause instanceof RuntimeFailure runtime) {
            return switch (runtime.reason()) {
                case TIMEOUT -> Outcome.TIMEOUT;
                case BACKPRESSURE -> Outcome.BACKPRESSURE;
                case NOT_LEADER, LEADERSHIP_CHANGED -> Outcome.NOT_LEADER;
                default -> Outcome.FAILURE;
            };
        }
        return Outcome.FAILURE;
    }

    private static void fail(CompletableFuture<Long> result, Reason reason) {
        result.completeExceptionally(new RuntimeFailure(reason));
    }
}

package io.hyperraft.runtime.replica;

import io.hyperraft.consensus.leadership.ReplicaRole;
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

    ReplicaReads(
            ReadIndexCoordinator index,
            int capacity,
            ReplicaDiagnostics diagnostics,
            ReplicaLifecycle lifecycle) {
        this.index = index;
        this.diagnostics = diagnostics;
        this.lifecycle = lifecycle;
        requests = new ArrayBlockingQueue<>(capacity);
        credits = new Semaphore(capacity);
    }

    synchronized CompletableFuture<Long> admit(long deadline) {
        CompletableFuture<Long> result = new CompletableFuture<>();
        if (!lifecycle.running()) {
            fail(result, Reason.SERVER_STOPPED);
        } else if (diagnostics.view().role() != ReplicaRole.LEADER) {
            fail(result, Reason.NOT_LEADER);
        } else if (System.nanoTime() >= deadline) {
            fail(result, Reason.TIMEOUT);
        } else if (!credits.tryAcquire()) {
            reject(result);
        } else {
            result.whenComplete((ignored, failure) -> credits.release());
            if (!requests.offer(new Request(deadline, result))) {
                reject(result);
            }
        }
        return result;
    }

    boolean tick(long now, ReplicaElection election, LogStorage log) {
        return index.tick(
                now,
                election.currentTerm(),
                election.role() == ReplicaRole.LEADER,
                log.entry(log.commitIndex())
                        .map(entry -> entry.term() == election.currentTerm())
                        .orElse(false),
                log.commitIndex());
    }

    boolean admitNext(long now, ReplicaElection election) {
        Request request = requests.poll();
        if (request == null) {
            return false;
        }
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
        index.invalidate(Reason.SERVER_STOPPED);
        Request request;
        while ((request = requests.poll()) != null) {
            request.result().completeExceptionally(cause);
        }
    }

    private void reject(CompletableFuture<Long> result) {
        fail(result, Reason.BACKPRESSURE);
    }

    private static void fail(CompletableFuture<Long> result, Reason reason) {
        result.completeExceptionally(new RuntimeFailure(reason));
    }
}

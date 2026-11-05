package io.hyperraft.runtime.replica;

import io.hyperraft.runtime.replica.election.ReplicaElection;
import io.hyperraft.storage.election.ElectionMetadata;
import io.hyperraft.storage.election.ElectionMetadataStorage;
import io.hyperraft.storage.log.LogStorage;
import io.hyperraft.observability.metric.StorageIoObservation;

import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Consumer;

/**
 * One in-flight durable operation, with continuations executed only by the
 * replica dispatcher.
 */
final class ReplicaStorage {
    private final ElectionMetadataStorage metadata;
    private final LogStorage log;
    private final Runnable publish;
    private final ElectionMetadata recoveredElection;
    private final StorageIoObservation observation;
    private ExecutorService executor;
    private Operation pending;
    private final StorageCompletionSignal completionSignal = new StorageCompletionSignal();

    ReplicaStorage(
            ElectionMetadataStorage metadata,
            LogStorage log,
            Runnable publish,
            ElectionMetadata recoveredElection) {
        this(metadata, log, publish, recoveredElection, StorageIoObservation.disabled());
    }

    ReplicaStorage(
            ElectionMetadataStorage metadata,
            LogStorage log,
            Runnable publish,
            ElectionMetadata recoveredElection,
            StorageIoObservation observation) {
        this.metadata = Objects.requireNonNull(metadata, "metadataStorage");
        this.log = Objects.requireNonNull(log, "log");
        this.publish = publish;
        this.recoveredElection = Objects.requireNonNull(recoveredElection, "recoveredElection");
        this.observation = Objects.requireNonNull(observation, "observation");
    }

    ElectionMetadata start(ExecutorService executor) {
        this.executor = Objects.requireNonNull(executor, "resources");
        return recoveredElection;
    }

    void saveElection(ReplicaElection election, Runnable after) {
        ElectionMetadata value = new ElectionMetadata(election.currentTerm(), election.votedFor());
        submit(() -> metadata.save(value), after, ignored -> {});
    }

    void submit(Runnable io, Runnable after, Consumer<Throwable> failed) {
        submit(io, after, failed, true, false);
    }

    /**
     * Admits a Leader append whose old durable prefix can be replicated in memory.
     * Term and destructive storage operations remain full protocol barriers.
     */
    void submitAppend(Runnable io, Runnable after, Consumer<Throwable> failed) {
        submit(io, after, failed, true, true);
    }

    /**
     * Persists a monotonic Leader commit without replacing its durable log prefix.
     *
     * <p>Memory-only replication and validated same-term ACK observation may
     * proceed. A new append, cold read or second commit still waits for completion.
     * Failure remains fatal and cannot notify Apply through the success callback.
     */
    void submitCommit(Runnable io, Runnable after, Consumer<Throwable> failed) {
        submit(io, after, failed, true, true);
    }

    boolean permitsMemoryReplication() {
        return pending != null && pending.memoryReplication();
    }

    /**
     * Submits temporary I/O whose failure leaves authoritative Raft state intact.
     *
     * <p>The failed continuation runs on the Replica owner when an accepted task
     * completes. It may reject the transfer and let the Replica process retries.
     */
    void submitRecoverable(Runnable io, Runnable after, Consumer<Throwable> failed) {
        submit(io, after, failed, false, false);
    }

    private void submit(Runnable io, Runnable after, Consumer<Throwable> failed,
                        boolean fatal, boolean memoryReplication) {
        if (pending != null) {
            throw new IllegalStateException("storage operation already in flight");
        }
        try {
            completionSignal.observeOwner();
            CompletableFuture<Void> future = CompletableFuture.runAsync(observation.queued(io), executor);
            pending = new Operation(future, after, failed, fatal, memoryReplication);
            future.whenComplete((ignored, failure) -> completionSignal.signal());
        } catch (RuntimeException failure) {
            if (failure instanceof RejectedExecutionException) {
                observation.backpressured();
            }
            failed.accept(failure);
            if (fatal) {
                throw failure;
            }
        }
    }

    boolean complete() {
        if (pending == null || !pending.future().isDone()) {
            return false;
        }
        Operation completed = pending;
        pending = null;
        try {
            completed.future().join();
        } catch (CompletionException failure) {
            completed.failed().accept(failure.getCause());
            if (completed.fatal()) {
                throw failure;
            }
            return true;
        }
        publish.run();
        completed.after().run();
        return true;
    }

    CompletableFuture<Void> pendingCompletion() {
        return pending == null ? CompletableFuture.completedFuture(null) : pending.future();
    }

    void stop(Throwable cause) {
        completionSignal.clear();
        Operation abandoned = pending;
        pending = null;
        if (abandoned != null) {
            abandoned.failed().accept(cause);
        }
    }

    boolean busy() {
        return pending != null;
    }

    LogStorage log() {
        return log;
    }

    private record Operation(
            CompletableFuture<Void> future, Runnable after, Consumer<Throwable> failed,
            boolean fatal, boolean memoryReplication) {}
}

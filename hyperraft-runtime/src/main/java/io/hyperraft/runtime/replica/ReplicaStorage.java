package io.hyperraft.runtime.replica;

import io.hyperraft.core.log.LogEntry;
import io.hyperraft.observability.metric.StorageIoObservation;
import io.hyperraft.runtime.config.AppendSettings;
import io.hyperraft.runtime.replica.election.ReplicaElection;
import io.hyperraft.storage.election.ElectionMetadata;
import io.hyperraft.storage.election.ElectionMetadataStorage;
import io.hyperraft.storage.log.LogStorage;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Consumer;

/**
 * Admits ordered storage work and collects protocol continuations on their owner.
 *
 * <p>The queue's shared worker advances disk consumption independently of owner
 * collection. Term-changing and destructive operations remain exclusive barriers.
 */
final class ReplicaStorage {
    private final ElectionMetadataStorage metadata;
    private final LogStorage log;
    private final Runnable publish;
    private final ElectionMetadata recoveredElection;
    private final StorageIoObservation observation;
    private final ReplicaReadySignal readySignal;
    private final OrderedStorageQueue queue;

    ReplicaStorage(ElectionMetadataStorage metadata, LogStorage log, Runnable publish,
                   ElectionMetadata recoveredElection) {
        this(metadata, log, publish, recoveredElection, StorageIoObservation.disabled());
    }

    ReplicaStorage(ElectionMetadataStorage metadata, LogStorage log, Runnable publish,
                   ElectionMetadata recoveredElection, StorageIoObservation observation) {
        this(metadata, log, publish, recoveredElection, observation, new ReplicaReadySignal());
    }

    ReplicaStorage(ElectionMetadataStorage metadata, LogStorage log, Runnable publish,
                   ElectionMetadata recoveredElection, StorageIoObservation observation,
                   ReplicaReadySignal readySignal) {
        this.metadata = Objects.requireNonNull(metadata, "metadataStorage");
        this.log = Objects.requireNonNull(log, "log");
        this.publish = publish;
        this.recoveredElection = Objects.requireNonNull(recoveredElection, "recoveredElection");
        this.observation = Objects.requireNonNull(observation, "observation");
        this.readySignal = Objects.requireNonNull(readySignal, "readySignal");
        queue = new OrderedStorageQueue(observation, readySignal);
    }

    void configureAppends(AppendSettings settings) {
        queue.configure(settings);
    }

    ElectionMetadata start(ExecutorService executor) {
        queue.start(executor);
        return recoveredElection;
    }

    void saveElection(ReplicaElection election, Runnable after) {
        ElectionMetadata value = new ElectionMetadata(election.currentTerm(), election.votedFor());
        submit(() -> metadata.save(value), after, ignored -> {});
    }

    void submit(Runnable io, Runnable after, Consumer<Throwable> failed) {
        submit(new StorageWrite.Action(io), OrderedStorageQueue.Kind.EXCLUSIVE,
                after, failed, true, () -> {});
    }

    /**
     * Queues an immutable Leader append for autonomous ordered consumption.
     * Adjacent compatible batches may be combined by the storage consumer.
     */
    void submitAppend(List<LogEntry> entries, ReplicaWriteTimeline timeline, Runnable after,
                      Consumer<Throwable> failed, Runnable released) {
        submit(new StorageWrite.Append(log, timeline, entries), OrderedStorageQueue.Kind.APPEND,
                after, failed, true, released);
    }

    void submitCommit(Runnable io, Runnable after, Consumer<Throwable> failed) {
        submit(new StorageWrite.Action(io), OrderedStorageQueue.Kind.COMMIT,
                after, failed, true, () -> {});
    }

    /**
     * Admits a newer typed, owner-qualified target while older targets remain
     * queued, executing or uncollected. Independent receipt credits stay bounded;
     * admission never changes an immutable command already taken by the worker.
     */
    void submitCommit(long index, long term, ReplicaWriteTimeline timeline,
                      Runnable after, Consumer<Throwable> failed) {
        submit(new StorageWrite.Commit(log, index, term, timeline), OrderedStorageQueue.Kind.COMMIT,
                after, failed, true, () -> {});
    }

    boolean canSubmitCommit() {
        return queue.canCommit();
    }

    /**
     * Checks lifecycle and exclusive storage barriers before quorum evaluation.
     */
    boolean canEvaluateCommit() {
        return queue.canEvaluateCommit();
    }

    boolean canSubmitCommit(long index, long term) {
        return queue.canCommit(index, term);
    }

    AppendCapacity appendCapacity() {
        return queue.capacity();
    }

    boolean permitsMemoryReplication() {
        return queue.permitsMemoryProgress();
    }

    /**
     * Temporary exclusive I/O may fail without invalidating authoritative state.
     */
    void submitRecoverable(Runnable io, Runnable after, Consumer<Throwable> failed) {
        submit(new StorageWrite.Action(io), OrderedStorageQueue.Kind.EXCLUSIVE,
                after, failed, false, () -> {});
    }

    private void submit(StorageWrite write, OrderedStorageQueue.Kind kind, Runnable after,
                        Consumer<Throwable> failed, boolean fatal, Runnable released) {
        try {
            queue.submit(new OrderedStorageQueue.Ticket(write, kind, after, failed, fatal,
                    observation.queued(() -> {}), released));
        } catch (RuntimeException failure) {
            released.run();
            if (failure instanceof RejectedExecutionException) {
                observation.backpressured();
            }
            failed.accept(failure);
            if (fatal) {
                throw failure;
            }
        }
    }

    void beginTurn() {
        readySignal.observeOwner();
        queue.beginOwnerBatch();
    }

    void finishTurn() {
        queue.finishOwnerBatch();
    }

    void abortTurn() {
        queue.abortOwnerBatch();
    }

    boolean complete() {
        return complete(true);
    }

    /**
     * Collects a bounded ready prefix, preserving each terminal callback in order.
     *
     * <p>Diagnostic publication precedes the first callback and follows a multiple-
     * receipt batch. Protocol callbacks still observe the authoritative durable
     * storage view; neither commit nor Apply is inferred from this publication.
     */
    boolean completeBatch(int limit, long deadline) {
        int completed = 0;
        while (completed < limit && (completed == 0 || System.nanoTime() < deadline)) {
            if (!complete(completed == 0)) {
                break;
            }
            completed++;
        }
        if (completed > 1) {
            publish.run();
        }
        return completed != 0;
    }

    private boolean complete(boolean publishBeforeCallback) {
        var completed = queue.completed();
        if (completed == null) {
            return false;
        }
        try {
            completed.completion.join();
        } catch (CompletionException failure) {
            completed.failed.accept(failure.getCause());
            if (completed.fatal) {
                throw failure;
            }
            return true;
        }
        try {
            if (publishBeforeCallback || completed.kind == OrderedStorageQueue.Kind.EXCLUSIVE) {
                publish.run();
            }
            completed.after.run();
        } catch (RuntimeException | Error failure) {
            completed.failed.accept(failure);
            throw failure;
        }
        return true;
    }

    CompletableFuture<Void> pendingCompletion() {
        return queue.pendingCompletion();
    }

    void stop(Throwable cause) {
        readySignal.clear();
        for (var ticket : queue.stop(cause)) {
            ticket.failed.accept(cause);
        }
    }

    boolean busy() {
        return queue.busy();
    }

    LogStorage log() {
        return log;
    }
}

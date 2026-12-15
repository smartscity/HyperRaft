package io.hyperraft.runtime.replica;

import io.hyperraft.runtime.replica.election.ReplicaElection;
import io.hyperraft.runtime.failure.RuntimeFailure;
import io.hyperraft.storage.election.ElectionMetadata;
import io.hyperraft.storage.election.ElectionMetadataStorage;
import io.hyperraft.storage.log.LogStorage;
import io.hyperraft.storage.log.PrefixCommitStorage;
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
    static final String ORDERED_WRITES = "hyperraft.experimental.orderedWrites";
    static final String WRITE_PIPELINE = "hyperraft.experimental.writePipeline";

    private final ElectionMetadataStorage metadata;
    private final LogStorage log;
    private final WritePolicy writes;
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
        writes = WritePolicy.select(log);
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
        submit(io, after, failed, Kind.BARRIER, null);
    }

    /**
     * Classifies a Follower operation after the role transition. It retains
     * the full storage barrier and fatal failure behavior.
     */
    void submitFollower(Runnable io, Runnable after, Consumer<Throwable> failed) {
        submit(io, after, failed, Kind.FOLLOWER_APPEND, null);
    }

    /**
     * Limits completion-driven idle waits to the submitting dispatcher and
     * an unfinished operation. Completed failures need prompt collection.
     */
    boolean awaitingFollowerStorage() {
        return pending != null && pending.kind() == Kind.FOLLOWER_APPEND
                && completionSignal.targetsCurrentThread() && !pending.future().isDone();
    }

    /**
     * Admits a Leader append whose old durable prefix can be replicated in memory.
     * Term and destructive storage operations remain full protocol barriers.
     * Synchronous rejection throws to the submitting owner. Only after acceptance
     * does the failure continuation own the append receipts.
     */
    void submitAppend(AppendCommitWindow prefix, Runnable io, Runnable after, Consumer<Throwable> failed) {
        submitAppend(null, prefix, io, after, failed);
    }

    void submitAppend(LeaderPublication publication, AppendCommitWindow prefix, Runnable io, Runnable after,
                      Consumer<Throwable> failed) {
        submit(io, after, failed, Kind.APPEND, prefix, publication);
    }

    /**
     * Persists a monotonic Leader commit without replacing its durable log prefix.
     *
     * <p>Memory-only replication and validated same-term ACK observation may
     * proceed. A commit covering the durable tail can also overlap a bounded
     * reserved publication. Its local I/O still waits for this commit to finish.
     * Failure remains fatal and cannot notify Apply through the success callback.
     */
    void submitCommit(long candidate, Runnable io, Runnable after, Consumer<Throwable> failed) {
        Kind kind = orderedLog() != null && candidate == log.lastIndex()
                ? Kind.TAIL_COMMIT : Kind.COMMIT;
        submit(io, after, failed, kind, null);
    }

    boolean permitsMemoryReplication() {
        return pending != null && pending.kind().memoryReplication;
    }

    /**
     * A completed successful mutation still owns the slot until collected.
     * Same-term ACKs may update claims before the owner rechecks the quorum.
     */
    boolean collectingPublication() {
        return pipeline() && permitsMemoryReplication()
                && pending.future().state() == java.util.concurrent.Future.State.SUCCESS;
    }

    /**
     * Only a successfully completed pair can use a second collection pass.
     * A standalone commit has no associated data publication.
     */
    boolean collectingPairedAppend() {
        return writes.pairedAcks() && collectingPublication()
                && pending.publication() != null && pending.publication().second() != null;
    }

    /**
     * The pipeline can bind a successor before append completion using the
     * immutable submitted range. Its I/O and peer offers remain behind that
     * append. Earlier peer offers require a stable tail commit.
     */
    boolean permitsReservation() {
        return pending != null && (pending.kind() == Kind.TAIL_COMMIT
                || pipeline() && pending.publication() != null);
    }

    long reservationBase() {
        return pending != null && pending.publication() != null
                ? pending.publication().entries().getLast().index() : log.lastIndex();
    }

    /**
     * Returns the publication window of the active append, if supported.
     */
    AppendCommitWindow prefixWindow() {
        return pending == null ? null : pending.prefix();
    }

    /**
     * Submits temporary I/O whose failure leaves authoritative Raft state intact.
     *
     * <p>The failed continuation runs on the Replica owner when an accepted task
     * completes. It may reject the transfer and let the Replica process retries.
     */
    void submitRecoverable(Runnable io, Runnable after, Consumer<Throwable> failed) {
        submit(io, after, failed, Kind.RECOVERABLE, null);
    }

    private void submit(Runnable io, Runnable after, Consumer<Throwable> failed,
                        Kind kind, AppendCommitWindow prefix) {
        submit(io, after, failed, kind, prefix, null);
    }

    private void submit(Runnable io, Runnable after, Consumer<Throwable> failed,
                        Kind kind, AppendCommitWindow prefix, LeaderPublication publication) {
        if (pending != null) {
            throw new IllegalStateException("storage operation already in flight");
        }
        try {
            if (executor == null) {
                throw new RuntimeFailure(RuntimeFailure.Reason.SERVER_STOPPED);
            }
            completionSignal.observeOwner();
            CompletableFuture<Void> future = CompletableFuture.runAsync(observation.queued(io), executor);
            pending = new Operation(future, after, failed, kind, prefix, publication);
            future.whenComplete((ignored, failure) -> completionSignal.signal());
        } catch (RuntimeException failure) {
            if (failure instanceof RejectedExecutionException) {
                observation.backpressured();
            }
            if (kind != Kind.APPEND) {
                failed.accept(failure);
            }
            if (kind.fatal) {
                throw failure;
            }
        }
    }

    /**
     * Collects a completed fatal worker failure before any protocol tick can
     * query an invalidated storage adapter. The ordinary failure continuation
     * retains responsibility for the accepted operation.
     */
    void checkFailure() {
        if (pending != null && pending.kind().fatal && pending.future().isCompletedExceptionally()) {
            complete();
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
            if (completed.kind().fatal) {
                throw failure;
            }
            return true;
        }
        try {
            publish.run();
        } catch (RuntimeException | Error failure) {
            completed.failed().accept(failure);
            throw failure;
        }
        completed.after().run();
        return true;
    }

    CompletableFuture<Void> pendingCompletion() {
        return pending == null ? CompletableFuture.completedFuture(null) : pending.future();
    }

    /**
     * Seals all submissions, including continuations still on the dispatcher
     * stack. The executor belongs to the Node. Keep any accepted operation
     * attached until the snapshot owners have obtained its actual completion.
     */
    void closeAdmission() {
        executor = null;
    }

    void stop(Throwable cause) {
        closeAdmission();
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

    /**
     * Optional port fixed at assembly. Without explicit opt-in even capable
     * adapters keep the ordinary reservation and publication barriers.
     */
    PrefixCommitStorage orderedLog() {
        return writes.ordered();
    }

    boolean pipeline() {
        return writes.pipeline();
    }

    /**
     * Only a commit covering the stable local tail can overlap a reserved
     * suffix's first peer send. An append's submitted end is not durable yet.
     */
    boolean persistingTailCommit() {
        return pending != null && pending.kind() == Kind.TAIL_COMMIT;
    }

    boolean commitSharing() {
        return writes.commitSharing();
    }

    /**
     * Samples the process options once. An ordinary adapter cannot
     * opt in to memory-only prefix reads or pipeline publication.
     */
    private record WritePolicy(PrefixCommitStorage ordered, boolean pipeline, boolean commitSharing,
                               boolean pairedAcks) {
        static WritePolicy select(LogStorage log) {
            if (log instanceof PrefixCommitStorage capable && Boolean.getBoolean(ORDERED_WRITES)) {
                boolean pipeline = Boolean.getBoolean(WRITE_PIPELINE);
                return new WritePolicy(capable, pipeline, pipeline && WriteTuning.commitSharing(),
                        pipeline && WriteTuning.pairedAcks());
            }
            return new WritePolicy(null, false, false, false);
        }
    }

    /**
     * The dispatcher's classification of the single active storage operation.
     */
    @lombok.RequiredArgsConstructor
    private enum Kind {
        BARRIER(true, false),
        FOLLOWER_APPEND(true, false),
        RECOVERABLE(false, false),
        APPEND(true, true),
        COMMIT(true, true),
        TAIL_COMMIT(true, true);

        private final boolean fatal;
        private final boolean memoryReplication;
    }

    private record Operation(
            CompletableFuture<Void> future, Runnable after, Consumer<Throwable> failed,
            Kind kind, AppendCommitWindow prefix, LeaderPublication publication) {}
}

package io.hyperraft.runtime.replica;

import io.hyperraft.runtime.replica.election.ReplicaElection;
import io.hyperraft.storage.election.ElectionMetadata;
import io.hyperraft.storage.election.ElectionMetadataStorage;
import io.hyperraft.storage.log.LogStorage;

import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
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
    private ExecutorService executor;
    private Operation pending;

    ReplicaStorage(
            ElectionMetadataStorage metadata,
            LogStorage log,
            Runnable publish,
            ElectionMetadata recoveredElection) {
        this.metadata = Objects.requireNonNull(metadata, "metadataStorage");
        this.log = Objects.requireNonNull(log, "log");
        this.publish = publish;
        this.recoveredElection = Objects.requireNonNull(recoveredElection, "recoveredElection");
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
        if (pending != null) {
            throw new IllegalStateException("storage operation already in flight");
        }
        try {
            pending = new Operation(CompletableFuture.runAsync(io, executor), after, failed);
        } catch (RuntimeException failure) {
            failed.accept(failure);
            throw failure;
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
            throw failure;
        }
        publish.run();
        completed.after().run();
        return true;
    }

    void stop(Throwable cause) {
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
            CompletableFuture<Void> future, Runnable after, Consumer<Throwable> failed) {}
}

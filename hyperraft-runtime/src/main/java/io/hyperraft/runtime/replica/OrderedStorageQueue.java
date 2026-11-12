package io.hyperraft.runtime.replica;

import io.hyperraft.observability.metric.StorageIoObservation;
import io.hyperraft.runtime.config.AppendSettings;
import io.hyperraft.runtime.failure.RuntimeFailure;
import io.hyperraft.runtime.failure.RuntimeFailure.Reason;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.function.Consumer;

/**
 * Owns bounded storage commands, completion retention and autonomous FIFO consumption.
 *
 * <p>One shared worker at a time performs I/O outside this object's monitor.
 * The protocol owner alone admits commands and consumes their callbacks. Credits
 * include queued, running and completed-but-uncollected entries. No callback is
 * executed by the storage worker. Exclusive commands require a fully drained queue.
 */
@lombok.RequiredArgsConstructor
final class OrderedStorageQueue {
    private static final int WORK_QUANTUM = 8;

    enum Kind {
        APPEND, COMMIT, EXCLUSIVE
    }

    private enum State {
        NEW, RUNNING, FAILED, STOPPED
    }

    private final ArrayDeque<Ticket> waiting = new ArrayDeque<>();
    private final ArrayDeque<Ticket> retained = new ArrayDeque<>();
    private final CommitProgress commits = new CommitProgress();
    private final StorageIoObservation observation;
    private final ReplicaReadySignal signal;
    private AppendSettings settings = AppendSettings.defaults();
    private ExecutorService executor;
    private State state = State.NEW;
    private boolean scheduled;
    private boolean ownerBatch;
    private int entries;
    private long bytes;

    @lombok.RequiredArgsConstructor
    static final class Ticket {
        final StorageWrite write;
        final Kind kind;
        final Runnable after;
        final Consumer<Throwable> failed;
        final boolean fatal;
        final Runnable started;
        final Runnable released;
        final CompletableFuture<Void> completion = new CompletableFuture<>();
    }

    synchronized void configure(AppendSettings settings) {
        if (state != State.NEW) {
            throw new IllegalStateException("storage settings are immutable while active");
        }
        this.settings = settings;
    }

    synchronized void start(ExecutorService executor) {
        if (state != State.NEW) {
            throw new IllegalStateException("storage consumer already started or stopped");
        }
        this.executor = java.util.Objects.requireNonNull(executor, "executor");
        state = State.RUNNING;
    }

    synchronized AppendCapacity capacity() {
        return state == State.RUNNING && memorySafe()
                ? new AppendCapacity(settings.capacity() - entries, settings.queuedBytes() - bytes)
                : AppendCapacity.NONE;
    }

    synchronized boolean canCommit() {
        return canEvaluateCommit() && commits.canSubmit();
    }

    synchronized boolean canCommit(long index, long term) {
        return canEvaluateCommit() && commits.canSubmit(index, term);
    }

    /**
     * Guards owner-side qualification even when receipt credits are exhausted.
     */
    synchronized boolean canEvaluateCommit() {
        return state == State.RUNNING && memorySafe();
    }

    synchronized boolean memorySafe() {
        return retained.isEmpty() || retained.getFirst().kind != Kind.EXCLUSIVE;
    }

    synchronized boolean permitsMemoryProgress() {
        return state == State.RUNNING && busy() && memorySafe();
    }

    synchronized boolean busy() {
        return !retained.isEmpty();
    }

    /**
     * Defers scheduling an idle append consumer until this bounded owner turn ends.
     * Existing workers keep consuming. Commit and exclusive commands start an
     * idle consumer immediately, retaining their ordered queue position.
     */
    synchronized void beginOwnerBatch() {
        if (ownerBatch) {
            throw new IllegalStateException("nested storage submission batch");
        }
        ownerBatch = true;
    }

    synchronized void finishOwnerBatch() {
        ownerBatch = false;
        if (state != State.RUNNING || scheduled || waiting.isEmpty()) {
            return;
        }
        scheduled = true;
        try {
            executor.execute(this::consume);
        } catch (RuntimeException failure) {
            state = State.FAILED;
            scheduled = false;
            rejectWaiting(failure);
            signal.signal();
            throw failure;
        }
    }

    synchronized void abortOwnerBatch() {
        ownerBatch = false;
    }

    /**
     * Transfers one immutable command, with rejection still owned by the caller.
     */
    synchronized void submit(Ticket ticket) {
        if (ticket.kind == Kind.COMMIT && state == State.RUNNING && !commits.hasCapacity()) {
            throw new RuntimeFailure(Reason.BACKPRESSURE);
        }
        if (state != State.RUNNING || !memorySafe()
                || (ticket.kind == Kind.EXCLUSIVE && busy())
                || (ticket.kind == Kind.COMMIT && !commits.canSubmit(ticket.write))) {
            throw new IllegalStateException("storage admission outside its ordered lifetime");
        }
        if (entries + ticket.write.entries() > settings.capacity()
                || bytes + ticket.write.bytes() > settings.queuedBytes()) {
            throw new RuntimeFailure(Reason.BACKPRESSURE);
        }
        if (ticket.write.entries() > settings.maxEntries() || ticket.write.bytes() > settings.maxBytes()) {
            throw new IllegalArgumentException("append exceeds physical batch limits");
        }
        if (ticket.kind == Kind.COMMIT) {
            commits.admit(ticket);
        }
        retained.addLast(ticket);
        waiting.addLast(ticket);
        entries += ticket.write.entries();
        bytes += ticket.write.bytes();
        if (!scheduled && (!ownerBatch || ticket.kind != Kind.APPEND)) {
            scheduled = true;
            try {
                executor.execute(this::consume);
            } catch (RuntimeException failure) {
                scheduled = false;
                waiting.removeLastOccurrence(ticket);
                retained.removeLastOccurrence(ticket);
                if (ticket.kind == Kind.COMMIT) {
                    commits.rejectLatest(ticket);
                }
                releaseCredit(ticket);
                throw failure;
            }
        }
    }

    /**
     * Collects one completed receipt in submission order; only the owner calls it.
     */
    synchronized Ticket completed() {
        if (retained.isEmpty() || !retained.getFirst().completion.isDone()) {
            return null;
        }
        Ticket ticket = retained.removeFirst();
        if (ticket.kind == Kind.COMMIT) {
            commits.collect(ticket);
        }
        releaseCredit(ticket);
        return ticket;
    }

    synchronized CompletableFuture<Void> pendingCompletion() {
        return CompletableFuture.allOf(retained.stream()
                .map(ticket -> ticket.completion).toArray(CompletableFuture[]::new));
    }

    /**
     * Cancels unstarted append/commit I/O and returns receipts for owner rejection.
     * Already executing I/O completes its future only after leaving storage.
     * An accepted exclusive operation still drains, including resource preparation
     * and cleanup whose handoff is awaited by snapshot shutdown.
     */
    synchronized List<Ticket> stop(Throwable cause) {
        state = State.STOPPED;
        if (waiting.isEmpty() || waiting.getFirst().kind != Kind.EXCLUSIVE) {
            rejectWaiting(cause);
        }
        var abandoned = List.copyOf(retained);
        retained.clear();
        commits.clear();
        entries = 0;
        bytes = 0;
        return abandoned;
    }

    private void releaseCredit(Ticket ticket) {
        entries -= ticket.write.entries();
        bytes -= ticket.write.bytes();
    }

    private record Batch(StorageWrite write, List<Ticket> tickets) {}

    private synchronized Batch take() {
        boolean stoppingExclusive = state == State.STOPPED && !waiting.isEmpty()
                && waiting.getFirst().kind == Kind.EXCLUSIVE;
        if ((state != State.RUNNING && !stoppingExclusive) || waiting.isEmpty()) {
            scheduled = false;
            return null;
        }
        Ticket first = waiting.removeFirst();
        StorageWrite write = first.write;
        var tickets = new ArrayList<Ticket>();
        tickets.add(first);
        while (!waiting.isEmpty()) {
            StorageWrite merged = write.merge(waiting.getFirst().write, settings);
            if (merged == null) {
                break;
            }
            write = merged;
            tickets.add(waiting.removeFirst());
        }
        return new Batch(write, List.copyOf(tickets));
    }

    private void consume() {
        for (int i = 0; i < WORK_QUANTUM; i++) {
            Batch batch = take();
            if (batch == null) {
                return;
            }
            Throwable failure = null;
            try {
                batch.tickets().forEach(ticket -> ticket.started.run());
                batch.write().execute();
            } catch (Throwable cause) {
                failure = cause;
            }
            boolean fatal = failure != null && batch.tickets().getFirst().fatal;
            if (fatal) {
                synchronized (this) {
                    if (state == State.RUNNING) {
                        state = State.FAILED;
                    }
                    rejectWaiting(failure);
                    scheduled = false;
                }
            }
            for (Ticket ticket : batch.tickets()) {
                ticket.released.run();
                if (failure == null) {
                    ticket.completion.complete(null);
                } else {
                    ticket.completion.completeExceptionally(failure);
                }
            }
            if (fatal) {
                signal.signal();
                return;
            }
            signal.signal();
        }
        yieldWorker();
    }

    private synchronized void yieldWorker() {
        if (state != State.RUNNING || waiting.isEmpty()) {
            scheduled = false;
            return;
        }
        try {
            executor.execute(this::consume);
        } catch (RuntimeException failure) {
            observation.backpressured();
            state = State.FAILED;
            scheduled = false;
            rejectWaiting(failure);
            signal.signal();
        }
    }

    private void rejectWaiting(Throwable cause) {
        while (!waiting.isEmpty()) {
            Ticket ticket = waiting.removeFirst();
            ticket.released.run();
            ticket.completion.completeExceptionally(cause);
        }
    }
}

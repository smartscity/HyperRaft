package io.hyperraft.runtime.precompute;

import io.hyperraft.consensus.leadership.ReplicaRole;
import io.hyperraft.core.command.Command;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.runtime.config.AppendSettings;
import io.hyperraft.runtime.replica.ReplicaRuntime;
import io.hyperraft.runtime.state.ApplyCoordinator;
import io.hyperraft.runtime.state.ApplyStatus;
import io.hyperraft.runtime.state.WriteApplication;
import io.hyperraft.transport.codec.CommandCodec;
import lombok.Builder;

import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;

/**
 * Caller-driven optional result-replication lane with one dependent batch in flight.
 *
 * <p>Call {@link #poll()} on a shared business worker, never a protocol/Aeron/State
 * worker. It never waits on an incomplete future. Multiple Groups/lanes share that
 * worker; the lane owns no executor. A Group's entities must have one such owner,
 * or the application's result command must deterministically reject version conflicts.
 *
 * <p>Success means majority commit and local Leader apply in the original term.
 * Timeouts after append are UNKNOWN_OUTCOME and never cancel committed application.
 * The lane waits for apply before computing its next dependent batch, even when all
 * local waiters have expired. Leadership loss invalidates its isolated preparation.
 */
public final class PrecomputedLane<C, S, R> implements AutoCloseable {
    private final ReplicaRuntime replica;
    private final ApplyCoordinator apply;
    private final Precomputation<C, S, R> computation;
    private final CommandCodec codec;
    private final PrecomputationQueue<C, R> queue;
    private Stage stage = new Idle();
    private volatile boolean closed;
    private final java.util.concurrent.atomic.AtomicBoolean advancing = new java.util.concurrent.atomic.AtomicBoolean();

    @Builder
    public PrecomputedLane(ReplicaRuntime replica, ApplyCoordinator apply,
                           Precomputation<C, S, R> computation, CommandCodec codec,
                           AppendSettings settings) {
        this.replica = Objects.requireNonNull(replica, "replica");
        this.apply = Objects.requireNonNull(apply, "apply");
        this.computation = Objects.requireNonNull(computation, "computation");
        this.codec = Objects.requireNonNull(codec, "codec");
        queue = new PrecomputationQueue<>(Objects.requireNonNull(settings, "settings"));
    }

    /**
     * Admits one immutable business request without executing it on the producer.
     */
    public CompletableFuture<R> submit(C request, Duration timeout) {
        Objects.requireNonNull(request, "request");
        if (timeout.isNegative() || timeout.isZero()) {
            throw new IllegalArgumentException("timeout");
        }
        long deadline = Math.addExact(System.nanoTime(), timeout.toNanos());
        return queue.offer(request, computation.requestBytes(request), deadline);
    }

    /**
     * Advances one bounded asynchronous state transition on the business owner.
     */
    public synchronized boolean poll() {
        if (closed || !advancing.compareAndSet(false, true)) {
            return false;
        }
        Stage before = stage;
        try {
            stage = stage.advance();
        } catch (RuntimeException failure) {
            stage.abort();
            stage = new Idle();
        } finally {
            advancing.set(false);
        }
        return stage != before;
    }

    @Override
    public synchronized void close() {
        if (!closed) {
            closed = true;
            queue.close();
            stage.abort();
        }
    }

    private boolean eligible(long term) {
        var view = replica.view();
        return !closed && view.running() && view.role() == ReplicaRole.LEADER && view.currentTerm() == term;
    }

    private abstract class Stage {
        abstract Stage advance();
        void abort() {}
    }

    private final class Idle extends Stage {
        @Override
        Stage advance() {
            var requests = queue.drain(System.nanoTime());
            if (requests.isEmpty()) {
                return this;
            }
            var flight = new Flight(requests, replica.view().currentTerm());
            if (!eligible(flight.term)) {
                flight.fail(PrecomputationFailure.Reason.NOT_LEADER);
                return new Idle();
            }
            try {
                return new Barrier(flight, replica.readIndex(flight.deadline));
            } catch (RuntimeException failure) {
                flight.fail(PrecomputationFailure.Reason.PREPARATION_FAILED);
                return new Idle();
            }
        }
    }

    private final class Flight {
        private final List<PrecomputationQueue.Request<C, R>> requests;
        private final long term;
        private final long deadline;
        private boolean released;

        Flight(List<PrecomputationQueue.Request<C, R>> requests, long term) {
            this.requests = requests;
            this.term = term;
            deadline = requests.stream().mapToLong(PrecomputationQueue.Request::deadline).max().orElseThrow();
        }

        void expire(PrecomputationFailure.Reason reason) {
            long now = System.nanoTime();
            requests.forEach(request -> {
                if (now >= request.deadline()) {
                    request.result().completeExceptionally(new PrecomputationFailure(reason));
                }
            });
        }

        void fail(PrecomputationFailure.Reason reason) {
            release();
            requests.forEach(request -> request.result().completeExceptionally(new PrecomputationFailure(reason)));
        }

        void release() {
            if (!released) {
                released = true;
                queue.release(requests);
            }
        }
    }

    private abstract class Preparing extends Stage {
        final Flight flight;

        Preparing(Flight flight) {
            this.flight = flight;
        }

        final boolean valid() {
            // Once selected, an expired member may still belong to an atomic
            // prepared business batch. Its caller must query by business ID.
            flight.expire(PrecomputationFailure.Reason.UNKNOWN_OUTCOME);
            return eligible(flight.term) && System.nanoTime() < flight.deadline;
        }

        @Override
        void abort() {
            flight.fail(PrecomputationFailure.Reason.PREPARATION_FAILED);
        }

        final Stage rejected() {
            flight.fail(PrecomputationFailure.Reason.NOT_LEADER);
            return new Idle();
        }
    }

    private final class Barrier extends Preparing {
        private final CompletableFuture<Long> barrier;

        Barrier(Flight flight, CompletableFuture<Long> barrier) {
            super(flight);
            this.barrier = barrier;
        }

        @Override
        Stage advance() {
            if (!valid()) {
                return rejected();
            }
            if (!barrier.isDone()) {
                return this;
            }
            long index = barrier.getNow(null);
            if (apply.view(replica.view().groupId()).appliedIndex() < index) {
                return this;
            }
            return new Snapshot(flight, apply.query(replica.view().groupId(), () -> {
                if (!eligible(flight.term)) {
                    throw new PrecomputationFailure(PrecomputationFailure.Reason.NOT_LEADER);
                }
                return computation.snapshot();
            }, flight.deadline));
        }
    }

    private final class Snapshot extends Preparing {
        private final CompletableFuture<S> snapshot;

        Snapshot(Flight flight, CompletableFuture<S> snapshot) {
            super(flight);
            this.snapshot = snapshot;
        }

        @Override
        Stage advance() {
            if (!valid()) {
                return rejected();
            }
            if (!snapshot.isDone()) {
                return this;
            }
            long started = System.nanoTime();
            Command<List<R>> command = computation.prepare(snapshot.getNow(null),
                    flight.requests.stream().map(PrecomputationQueue.Request::command).toList());
            byte[] bytes = codec.encode(command);
            io.hyperraft.observability.WriteTimeline.record(replica.view().nodeId().value(),
                    replica.view().groupId().value(), io.hyperraft.observability.WriteTimeline.Stage.PREPARED,
                    0, 0, flight.requests.size(), bytes.length, System.nanoTime() - started);
            if (bytes.length > 32768) {
                throw new IllegalArgumentException("prepared log exceeds 32 KiB");
            }
            if (!valid()) {
                return rejected();
            }
            WriteApplication waiting = apply.reserveWrite(replica.view().groupId(),
                    flight.deadline, () -> eligible(flight.term));
            try {
                return new Submitted(flight, command, waiting,
                        replica.append(bytes, waiting, flight.term));
            } catch (RuntimeException failure) {
                waiting.close();
                throw failure;
            }
        }
    }

    private final class Submitted extends Stage {
        private final Flight flight;
        private final Command<List<R>> command;
        private final WriteApplication waiting;
        private final CompletableFuture<LogEntry> append;

        Submitted(Flight flight, Command<List<R>> command, WriteApplication waiting,
                  CompletableFuture<LogEntry> append) {
            this.flight = flight;
            this.command = command;
            this.waiting = waiting;
            this.append = append;
        }

        @Override
        Stage advance() {
            flight.expire(PrecomputationFailure.Reason.UNKNOWN_OUTCOME);
            if (System.nanoTime() >= flight.deadline) {
                waiting.close();
            }
            if (!eligible(flight.term)
                    || apply.view(replica.view().groupId()).status() == ApplyStatus.APPLY_FAILED) {
                abort();
                return new Idle();
            }
            if (!append.isDone()) {
                return this;
            }
            LogEntry entry = append.getNow(null);
            if (apply.view(replica.view().groupId()).appliedIndex() < entry.index()) {
                return this;
            }
            if (waiting.state() == WriteApplication.State.READY) {
                List<R> results = codec.decodeResult(command, waiting.bytes());
                if (results.size() != flight.requests.size()) {
                    throw new IllegalStateException("prepared result count does not match requests");
                }
                io.hyperraft.observability.WriteTimeline.record(replica.view().nodeId().value(),
                        replica.view().groupId().value(), io.hyperraft.observability.WriteTimeline.Stage.RESPONSE,
                        entry.index(), entry.index(), flight.requests.size(), 0, 0);
                flight.release();
                for (int i = 0; i < results.size(); i++) {
                    flight.requests.get(i).result().complete(results.get(i));
                }
            } else if (waiting.state() != WriteApplication.State.CLOSED) {
                throw new IllegalStateException("prepared result was not encoded");
            }
            waiting.close();
            flight.release();
            return new Idle();
        }

        @Override
        void abort() {
            waiting.close();
            flight.fail(PrecomputationFailure.Reason.UNKNOWN_OUTCOME);
        }
    }
}

package io.hyperraft.benchmark;

import com.alipay.sofa.jraft.Status;
import com.alipay.sofa.jraft.closure.ReadIndexClosure;
import io.hyperraft.benchmark.account.AccountModel.Request;
import io.hyperraft.benchmark.account.AccountModel.Result;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * Caller-owned bounded JRaft admission with one dependent preparation flight.
 *
 * <p>Normal commands append independently. Prepared batches wait for a native
 * ReadIndex/applied barrier, compute on an immutable COW snapshot and await apply
 * before selecting the next batch. Expired callers do not cancel native tasks.
 */
final class JraftAccountLane implements AutoCloseable {
    private enum Stage { BARRIER, SUBMITTED }

    private record Pending(Request request, long deadline, CompletableFuture<Result> result) {}

    private final JraftAccountReplica leader;
    private final AccountComparisonTarget.Mode mode;
    private final long term;
    private final List<Pending> pending = new ArrayList<>();
    private Flight flight;
    private boolean closed;

    private static final class Flight {
        final List<Pending> requests;
        final CompletableFuture<Long> barrier = new CompletableFuture<>();
        Stage stage = Stage.BARRIER;
        CompletableFuture<List<Result>> applied;

        Flight(List<Pending> requests) {
            this.requests = requests;
        }
    }

    JraftAccountLane(JraftAccountReplica leader, AccountComparisonTarget.Mode mode) {
        this.leader = leader;
        this.mode = mode;
        term = leader.machine().term();
    }

    CompletableFuture<Result> submit(Request request, Duration timeout) {
        if (closed || pending.size() >= 256 || timeout.isNegative() || timeout.isZero()) {
            return CompletableFuture.failedFuture(new IllegalStateException("account admission rejected"));
        }
        var result = new CompletableFuture<Result>();
        var write = new Pending(request, System.nanoTime() + timeout.toNanos(), result);
        pending.add(write);
        if (mode == AccountComparisonTarget.Mode.NORMAL) {
            try {
                leader.append(request, term).whenComplete((value, failure) -> {
                    if (failure != null) {
                        result.completeExceptionally(failure);
                    } else {
                        result.complete(value);
                    }
                });
            } catch (RuntimeException failure) {
                result.completeExceptionally(failure);
            }
        }
        return result;
    }

    boolean poll() {
        if (closed) {
            return false;
        }
        if (!leader.node().isLeader() || leader.machine().term() != term
                || leader.machine().failure() != null) {
            close();
            return true;
        }
        for (Pending write : pending) {
            if (System.nanoTime() >= write.deadline()) {
                write.result().completeExceptionally(new IllegalStateException("UNKNOWN_OUTCOME: account timeout"));
            }
        }
        // Active credits stay held until committed apply resolves the flight.
        pending.removeIf(write -> write.result().isDone()
                && (flight == null || !flight.requests.contains(write)));
        if (mode == AccountComparisonTarget.Mode.NORMAL) {
            return false;
        }
        try {
            if (flight == null) {
                if (pending.isEmpty()) {
                    return false;
                }
                begin();
                return true;
            }
            return advance();
        } catch (RuntimeException failure) {
            flight.requests.forEach(write -> write.result().completeExceptionally(failure));
            pending.removeAll(flight.requests);
            flight = null;
            return true;
        }
    }

    private void begin() {
        Flight selected = new Flight(List.copyOf(pending.subList(0, Math.min(32, pending.size()))));
        flight = selected;
        leader.node().readIndex(new byte[0], new ReadIndexClosure() {
            @Override
            public void run(Status status, long index, byte[] context) {
                if (status.isOk()) {
                    selected.barrier.complete(index);
                } else {
                    selected.barrier.completeExceptionally(new IllegalStateException("ReadIndex failed: " + status));
                }
            }
        });
    }

    private boolean advance() {
        if (flight.stage == Stage.BARRIER) {
            if (!flight.barrier.isDone()) {
                return false;
            }
            long index = flight.barrier.join();
            if (leader.node().getLastAppliedLogIndex() < index) {
                return false;
            }
            var machine = leader.machine().account();
            var batch = machine.prepare(machine.snapshot(),
                    flight.requests.stream().map(Pending::request).toList());
            flight.applied = leader.append(batch, term);
            flight.stage = Stage.SUBMITTED;
            return true;
        }
        if (!flight.applied.isDone()) {
            return false;
        }
        List<Result> results = flight.applied.join();
        if (results.size() != flight.requests.size()) {
            throw new IllegalStateException("account batch result count");
        }
        for (int i = 0; i < results.size(); i++) {
            flight.requests.get(i).result().complete(results.get(i));
        }
        pending.removeAll(flight.requests);
        flight = null;
        return true;
    }

    @Override
    public void close() {
        closed = true;
        pending.forEach(write -> write.result().completeExceptionally(
                new IllegalStateException("UNKNOWN_OUTCOME: account lane closed")));
        pending.clear();
    }
}

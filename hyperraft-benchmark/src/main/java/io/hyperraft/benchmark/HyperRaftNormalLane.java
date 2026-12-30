package io.hyperraft.benchmark;

import io.hyperraft.benchmark.account.AccountModel.Request;
import io.hyperraft.benchmark.account.AccountModel.Result;
import io.hyperraft.benchmark.account.AccountStateMachine;
import io.hyperraft.consensus.leadership.ReplicaRole;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.runtime.replica.ReplicaView;
import io.hyperraft.server.HyperRaftServer;
import io.hyperraft.transport.codec.CommandCodec;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * Owns bounded normal-write receipts for one benchmark Group.
 *
 * <p>The driving thread alone submits, polls and closes. Local append durability
 * never completes a business request: committed Apply and receipt identity must
 * both be visible in the original Leader term. No worker is allocated here.
 */
final class HyperRaftNormalLane implements AutoCloseable {
    private record Pending(Request request, long deadline, CompletableFuture<LogEntry> append,
                           CompletableFuture<Result> result) {}


    private final GroupId group;
    private final HyperRaftServer leader;
    private final AccountStateMachine machine;
    private final CommandCodec codec;
    private final long term;
    private final List<Pending> pending = new ArrayList<>();
    private final boolean coordinated = Boolean.getBoolean("hyperraft.experimental.coordinatedWrites");
    private boolean closed;

    HyperRaftNormalLane(GroupId group, HyperRaftServer leader,
                        AccountStateMachine machine, CommandCodec codec) {
        this.group = group;
        this.leader = leader;
        this.machine = machine;
        this.codec = codec;
        this.term = leader.view(group).currentTerm();
    }

    CompletableFuture<Result> submit(Request request, Duration timeout) {
        if (closed || pending.size() >= 256 || timeout.isNegative() || timeout.isZero()) {
            return CompletableFuture.failedFuture(new IllegalStateException("account admission rejected"));
        }
        var result = new CompletableFuture<Result>();
        try {
            pending.add(new Pending(request, System.nanoTime() + timeout.toNanos(),
                    leader.replica(group).append(codec.encode(request), null, term), result));
        } catch (RuntimeException failure) {
            result.completeExceptionally(failure);
        }
        return result;
    }

    /**
     * A sweep may reuse a negative readiness check until the next poll.
     * Every success still validates the live Leader term and its own deadline.
     */
    public boolean poll() {
        int before = pending.size();
        ReplicaView observed = null;
        long applied = -1;
        var iterator = pending.iterator();
        while (iterator.hasNext()) {
            Pending write = iterator.next();
            try {
                if (observed == null || !coordinated) {
                    observed = leader.view(group);
                }
                var view = observed;
                if (!view.running() || view.role() != ReplicaRole.LEADER || view.currentTerm() != term
                        || System.nanoTime() >= write.deadline()) {
                    throw new IllegalStateException("UNKNOWN_OUTCOME: account term changed or timed out");
                }
                if (!write.append().isDone()) {
                    continue;
                }
                long index = write.append().join().index();
                if (view.commitIndex() < index) {
                    continue;
                }
                if (applied < 0 || !coordinated) {
                    applied = leader.applyView(group).appliedIndex();
                }
                if (applied < index) {
                    continue;
                }
                if (coordinated) {
                    view = leader.view(group);
                    if (!view.running() || view.role() != ReplicaRole.LEADER || view.currentTerm() != term
                            || view.commitIndex() < index || System.nanoTime() >= write.deadline()) {
                        throw new IllegalStateException("UNKNOWN_OUTCOME: account term changed or timed out");
                    }
                }
                var fact = machine.snapshot().receipts().get(write.request().id());
                if (fact == null || !fact.request().equals(write.request())) {
                    throw new IllegalStateException("account receipt unavailable or conflicting");
                }
                io.hyperraft.benchmark.diagnostics.AccountStageTrace.emit("BIND",
                        view.nodeId().value(), write.request().id(), index, index, 0, 0);
                Result value = fact.result();
                write.result().complete(codec.decodeResult(write.request(), codec.encodeResult(write.request(), value)));
            } catch (RuntimeException failure) {
                write.result().completeExceptionally(failure);
            }
            iterator.remove();
        }
        return pending.size() != before;
    }


    @Override
    public void close() {
        closed = true;
        pending.forEach(write -> write.result().completeExceptionally(
                new IllegalStateException("UNKNOWN_OUTCOME: account target closed")));
        pending.clear();
    }
}

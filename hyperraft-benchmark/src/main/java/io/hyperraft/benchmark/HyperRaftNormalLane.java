package io.hyperraft.benchmark;

import io.hyperraft.benchmark.account.AccountModel.Request;
import io.hyperraft.benchmark.account.AccountModel.Result;
import io.hyperraft.benchmark.account.AccountStateMachine;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.server.HyperRaftServer;
import io.hyperraft.transport.codec.CommandCodec;
import io.hyperraft.transport.rpc.WriteStatus;
import java.time.Duration;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Adapts production Apply-driven result delivery to the account Benchmark.
 *
 * <p>The result dispatcher decodes the actual encoded business response. There
 * is no commit/Apply polling or receipt-map lookup. Closing this bounded adapter
 * fails its local futures without cancelling an accepted replicated command.
 */
final class HyperRaftNormalLane implements AutoCloseable {
    private final GroupId group;
    private final HyperRaftServer leader;
    private final CommandCodec codec;
    private final long term;
    private final Set<CompletableFuture<Result>> pending = ConcurrentHashMap.newKeySet();
    private boolean closed;

    HyperRaftNormalLane(GroupId group, HyperRaftServer leader,
                        AccountStateMachine machine, CommandCodec codec) {
        this.group = group;
        this.leader = leader;
        this.codec = codec;
        this.term = leader.view(group).currentTerm();
    }

    synchronized CompletableFuture<Result> submit(Request request, Duration timeout) {
        if (closed || pending.size() >= 256 || timeout.isNegative() || timeout.isZero()) {
            return CompletableFuture.failedFuture(new IllegalStateException("account admission rejected"));
        }
        var result = new CompletableFuture<Result>();
        pending.add(result);
        try {
            leader.writeLocally(group, request.id(), codec.encode(request), term, timeout)
                    .whenComplete((response, failure) -> {
                        try {
                            if (failure != null) {
                                result.completeExceptionally(failure);
                            } else if (response.status() != WriteStatus.SUCCESS) {
                                result.completeExceptionally(new IllegalStateException(response.status().name()));
                            } else {
                                io.hyperraft.benchmark.diagnostics.AccountStageTrace.emit("BIND",
                                        leader.view(group).nodeId().value(), request.id(),
                                        response.logIndex(), response.logIndex(), 0, 0);
                                result.complete(codec.decodeResult(request, response.body()));
                            }
                        } catch (RuntimeException decodeFailure) {
                            result.completeExceptionally(decodeFailure);
                        } finally {
                            pending.remove(result);
                        }
                    });
        } catch (RuntimeException failure) {
            pending.remove(result);
            result.completeExceptionally(failure);
        }
        return result;
    }

    public boolean poll() {
        return false;
    }

    @Override
    public synchronized void close() {
        closed = true;
        pending.forEach(result -> result.completeExceptionally(
                new IllegalStateException("UNKNOWN_OUTCOME: account target closed")));
        pending.clear();
    }
}

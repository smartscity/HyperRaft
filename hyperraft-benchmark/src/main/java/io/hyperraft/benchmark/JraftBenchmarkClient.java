package io.hyperraft.benchmark;

import com.alipay.sofa.jraft.option.RpcOptions;
import com.alipay.sofa.jraft.rpc.InvokeCallback;
import com.alipay.sofa.jraft.rpc.RpcClient;
import com.alipay.sofa.jraft.util.Endpoint;
import com.alipay.sofa.jraft.util.RpcFactoryHelper;
import io.hyperraft.client.WriteFailure;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.tools.concurrent.ManagedExecutor;
import io.hyperraft.transport.rpc.WriteStatus;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executor;

/**
 * Owns bounded native Bolt requests and their completion lifecycle, without retry.
 *
 * <p>Admission and pending ownership are synchronized. Transport errors after
 * dispatch remain UNKNOWN_OUTCOME. Shutdown explicitly completes pending work.
 */
final class JraftBenchmarkClient implements BenchmarkWriteClient {
    private final RpcClient rpc;
    private final Endpoint endpoint;
    private final int maximum;
    private final GroupId groupId;
    private final ManagedExecutor callbacks;
    private final Set<CompletableFuture<Long>> pending = new HashSet<>();
    private boolean closed;

    JraftBenchmarkClient(Endpoint endpoint, int maximum) {
        this(endpoint, maximum, JraftBenchmarkCluster.GROUP);
    }

    JraftBenchmarkClient(Endpoint endpoint, int maximum, GroupId groupId) {
        if (maximum < 1 || maximum > 512) {
            throw new IllegalArgumentException("inflight outside bounds");
        }
        this.endpoint = endpoint.copy();
        this.groupId = java.util.Objects.requireNonNull(groupId, "groupId");
        this.maximum = maximum;
        callbacks = JraftBenchmarkWorkers.open("jraft-benchmark-callback");
        try {
            rpc = RpcFactoryHelper.rpcFactory().createRpcClient();
        } catch (RuntimeException failure) {
            callbacks.close();
            throw failure;
        }
        try {
            if (!rpc.init(new RpcOptions())) {
                throw new IllegalStateException("native client initialization failed");
            }
        } catch (RuntimeException failure) {
            try {
                close();
            } catch (RuntimeException cleanupFailure) {
                failure.addSuppressed(cleanupFailure);
            }
            throw failure;
        }
    }

    @Override
    public synchronized CompletionStage<Long> execute(
            GroupId group, BenchmarkCluster.IncrementCommand command) {
        if (closed || !group.equals(groupId)) {
            return CompletableFuture.failedFuture(new IllegalStateException("client closed or wrong Group"));
        }
        if (pending.size() >= maximum) {
            return CompletableFuture.failedFuture(new WriteFailure(WriteStatus.BACKPRESSURE));
        }
        byte[] payload = new CounterCodec().encode(command);
        CompletableFuture<Long> future = new CompletableFuture<>();
        pending.add(future);
        try {
            rpc.invokeAsync(endpoint, payload, new InvokeCallback() {
                @Override
                public Executor executor() {
                    return callbacks.executor();
                }

                @Override
                public void complete(Object response, Throwable error) {
                    finish(future, response, error);
                }
            }, 30000);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            finish(future, null, interrupted);
        } catch (Exception failure) {
            finish(future, null, failure);
        }
        return future;
    }

    private void finish(CompletableFuture<Long> future, Object response, Throwable error) {
        synchronized (this) {
            if (!pending.remove(future)) {
                return;
            }
        }
        if (error == null && response instanceof long[] values
                && values.length == 2 && values[0] == 0) {
            future.complete(values[1]);
        } else {
            future.completeExceptionally(new WriteFailure(WriteStatus.UNKNOWN_OUTCOME));
        }
    }

    @Override
    public synchronized int inflightCount() {
        return pending.size();
    }

    @Override
    public void close() {
        Set<CompletableFuture<Long>> abandoned;
        synchronized (this) {
            if (closed) {
                return;
            }
            closed = true;
            abandoned = Set.copyOf(pending);
            pending.clear();
        }
        abandoned.forEach(future -> future.completeExceptionally(
                new WriteFailure(WriteStatus.UNKNOWN_OUTCOME)));
        try {
            rpc.shutdown();
        } finally {
            callbacks.close();
        }
    }
}

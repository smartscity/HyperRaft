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
import java.util.Map;
import java.util.stream.Collectors;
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
    private final Map<GroupId, Endpoint> routes;
    private final int maximum;
    private final ManagedExecutor callbacks;
    private final Set<CompletableFuture<Long>> pending = new HashSet<>();
    private boolean closed;

    JraftBenchmarkClient(Endpoint endpoint, int maximum) {
        this(endpoint, maximum, JraftBenchmarkCluster.GROUP);
    }

    JraftBenchmarkClient(Endpoint endpoint, int maximum, GroupId groupId) {
        this(Map.of(groupId, endpoint), maximum);
    }

    JraftBenchmarkClient(Map<GroupId, Endpoint> routes, int maximum) {
        if (maximum < 1 || maximum > 512) {
            throw new IllegalArgumentException("inflight outside bounds");
        }
        if (routes.isEmpty() || routes.size() > 500) {
            throw new IllegalArgumentException("Group routes outside bounds");
        }
        this.routes = routes.entrySet().stream().collect(Collectors.toUnmodifiableMap(
                Map.Entry::getKey, entry -> entry.getValue().copy()));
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
        if (closed || !routes.containsKey(group)) {
            return CompletableFuture.failedFuture(new IllegalStateException("client closed or wrong Group"));
        }
        if (pending.size() >= maximum) {
            return CompletableFuture.failedFuture(new WriteFailure(WriteStatus.BACKPRESSURE));
        }
        byte[] payload = new JraftCounterRequest(group, new CounterCodec().encode(command)).encode();
        CompletableFuture<Long> future = new CompletableFuture<>();
        pending.add(future);
        try {
            rpc.invokeAsync(routes.get(group), payload, new InvokeCallback() {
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

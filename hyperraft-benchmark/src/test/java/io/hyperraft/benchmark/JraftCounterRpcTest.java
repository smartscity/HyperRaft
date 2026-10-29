package io.hyperraft.benchmark;

import static org.junit.jupiter.api.Assertions.*;

import com.alipay.sofa.jraft.Node;
import com.alipay.sofa.jraft.entity.Task;
import com.alipay.sofa.jraft.rpc.RpcContext;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * Verifies RPC workers remain available while accepted Raft tasks await apply.
 */
@Timeout(15)
final class JraftCounterRpcTest {
    @Test
    void unknownGroupAndMalformedEnvelopeCannotReachApply() {
        var lookups = new java.util.concurrent.atomic.AtomicInteger();
        var responses = new ArrayList<long[]>();
        RpcContext context = (RpcContext) Proxy.newProxyInstance(RpcContext.class.getClassLoader(),
                new Class<?>[] {RpcContext.class}, (proxy, method, args) -> {
                    if (method.getName().equals("sendResponse")) {
                        responses.add((long[]) args[0]);
                        return null;
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
        var rpc = new JraftCounterRpc(group -> {
            lookups.incrementAndGet();
            return null;
        }, Runnable::run);
        rpc.handleRequest(context, new JraftCounterRequest(new io.hyperraft.core.identity.GroupId("missing"),
                new CounterCodec().encode(new CounterCodec().command(32))).encode());
        rpc.handleRequest(context, new byte[4]);
        assertEquals(1, lookups.get(), "malformed envelopes fail before routing");
        assertEquals(2, responses.size());
        responses.forEach(response -> assertArrayEquals(new long[] {1, 0}, response));
    }

    @Test
    void moreRequestsThanWorkersReachRaftWithoutEarlySuccess() throws Exception {
        var tasks = new ConcurrentLinkedQueue<Task>();
        var accepted = new CountDownLatch(8);
        Node node = (Node) Proxy.newProxyInstance(Node.class.getClassLoader(), new Class<?>[] {Node.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("isLeader")) {
                        return true;
                    }
                    if (method.getName().equals("apply")) {
                        tasks.add((Task) args[0]);
                        accepted.countDown();
                        return null;
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
        try (var workers = JraftBenchmarkWorkers.open("rpc-adapter-test")) {
            var rpc = new JraftCounterRpc(group -> group.equals(JraftBenchmarkCluster.GROUP) ? node : null, workers.executor());
            List<CompletableFuture<long[]>> responses = new ArrayList<>();
            for (int i = 0; i < 8; i++) {
                var response = new CompletableFuture<long[]>();
                responses.add(response);
                RpcContext context = (RpcContext) Proxy.newProxyInstance(RpcContext.class.getClassLoader(),
                        new Class<?>[] {RpcContext.class}, (proxy, method, args) -> {
                            if (method.getName().equals("sendResponse")) {
                                assertTrue(Thread.currentThread().getName().startsWith("rpc-adapter-test-"));
                                response.complete((long[]) args[0]);
                                return null;
                            }
                            throw new UnsupportedOperationException(method.getName());
                        });
                workers.executor().execute(() -> rpc.handleRequest(context,
                        new JraftCounterRequest(JraftBenchmarkCluster.GROUP,
                                new CounterCodec().encode(new CounterCodec().command(32))).encode()));
            }
            assertTrue(accepted.await(5, TimeUnit.SECONDS), "four workers must not cap accepted Raft tasks at four");
            assertTrue(responses.stream().noneMatch(CompletableFuture::isDone), "admission is not successful apply");
            long value = 1;
            for (Task task : tasks) {
                ((JraftCounterStateMachine.Completion) task.getDone()).applied(value++);
            }
            var values = new java.util.HashSet<Long>();
            for (var response : responses) {
                long[] result = response.get(5, TimeUnit.SECONDS);
                assertEquals(0, result[0]);
                values.add(result[1]);
            }
            assertEquals(java.util.Set.of(1L, 2L, 3L, 4L, 5L, 6L, 7L, 8L), values);
        }
    }
}

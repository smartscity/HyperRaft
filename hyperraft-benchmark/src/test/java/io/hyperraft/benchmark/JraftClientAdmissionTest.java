package io.hyperraft.benchmark;

import static org.junit.jupiter.api.Assertions.*;

import com.alipay.sofa.jraft.rpc.RaftRpcServerFactory;
import com.alipay.sofa.jraft.rpc.RpcContext;
import com.alipay.sofa.jraft.rpc.RpcProcessor;
import com.alipay.sofa.jraft.util.Endpoint;
import io.hyperraft.client.WriteFailure;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.transport.rpc.WriteStatus;
import java.net.ServerSocket;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * Holds actual native TCP responses to deterministically check cross-Group admission.
 *
 * <p>This transport fixture does not simulate Raft or provide benchmark evidence.
 */
@Timeout(30)
final class JraftClientAdmissionTest {
    @Test
    void groupsShareOneInflightBudgetAndCloseCompletesAcceptedWork() throws Exception {
        int port;
        try (var socket = new ServerSocket(0)) {
            port = socket.getLocalPort();
        }
        var endpoint = new Endpoint("127.0.0.1", port);
        var pending = new ArrayBlockingQueue<RpcContext>(2);
        var received = new ArrayBlockingQueue<GroupId>(2);
        var rpc = RaftRpcServerFactory.createRaftRpcServer(endpoint);
        try (var workers = JraftBenchmarkWorkers.open("admission-test")) {
            rpc.registerProcessor(new RpcProcessor<byte[]>() {
                @Override
                public String interest() {
                    return byte[].class.getName();
                }

                @Override
                public Executor executor() {
                    return workers.executor();
                }

                @Override
                public void handleRequest(RpcContext context, byte[] request) {
                    received.add(JraftCounterRequest.decode(request).group());
                    pending.add(context);
                }
            });
            assertTrue(rpc.init(null));
            GroupId a = new GroupId("group-a");
            GroupId b = new GroupId("group-b");
            try (var client = new JraftBenchmarkClient(Map.of(a, endpoint, b, endpoint), 1)) {
                var command = new CounterCodec().command(32);
                var first = client.execute(a, command).toCompletableFuture();
                RpcContext held = pending.poll(10, TimeUnit.SECONDS);
                assertNotNull(held);
                assertEquals(a, received.poll());
                assertEquals(1, client.inflightCount());
                var rejected = assertThrows(java.util.concurrent.CompletionException.class,
                        () -> client.execute(b, command).toCompletableFuture().join());
                assertEquals(WriteStatus.BACKPRESSURE, ((WriteFailure) rejected.getCause()).status());
                assertFalse(first.isDone());
                held.sendResponse(new long[] {0, 1});
                assertEquals(1L, first.get(10, TimeUnit.SECONDS));
                assertEquals(0, client.inflightCount());
                var second = client.execute(b, command).toCompletableFuture();
                assertNotNull(pending.poll(10, TimeUnit.SECONDS));
                assertEquals(b, received.poll());
                client.close();
                var abandoned = assertThrows(java.util.concurrent.CompletionException.class, second::join);
                assertEquals(WriteStatus.UNKNOWN_OUTCOME, ((WriteFailure) abandoned.getCause()).status());
                assertEquals(0, client.inflightCount());
            }
        } finally {
            rpc.shutdown();
        }
    }
}

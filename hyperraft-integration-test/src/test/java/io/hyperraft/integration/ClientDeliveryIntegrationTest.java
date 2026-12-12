package io.hyperraft.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.hyperraft.client.HyperRaftClient;
import io.hyperraft.client.WriteFailure;
import io.hyperraft.client.WriteRetryPolicy;
import io.hyperraft.core.command.Command;
import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.query.Query;
import io.hyperraft.core.state.StateMachine;
import io.hyperraft.runtime.config.ElectionConfig;
import io.hyperraft.server.config.TypedWriteSettings;
import io.hyperraft.transport.aeron.config.AeronTransportConfig;
import io.hyperraft.transport.codec.DefaultCommandCodec;
import io.hyperraft.transport.rpc.WriteStatus;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

final class ClientDeliveryIntegrationTest {
    private static final GroupId GROUP = new GroupId("delivery");
    private static final Duration WAIT = Duration.ofSeconds(15);
    private final Gate first = new Gate();
    private final Gate second = new Gate();
    private volatile NodeId leader;

    @Test
    void reusedReplyEndpointIgnoresOldSuccessWhileNewApplyIsBlocked(@TempDir Path root)
            throws Exception {
        try (var cluster = cluster(root)) {
            int index = start(cluster);
            Endpoint reply;
            CompletableFuture<Integer> old;
            try (var original = client(cluster, null)) {
                reply = original.replyEndpoint();
                old = original.execute(GROUP, new Echo(17)).toCompletableFuture();
                first.awaitEntry();
            } catch (Throwable failure) {
                first.release();
                throw failure;
            }
            try (var replacement = client(cluster, reply)) {
                assertUnknown(old);
                var fresh = replacement.execute(GROUP, new Echo(91)).toCompletableFuture();
                cluster.await(() -> cluster.server(index).pendingWrites(GROUP) == 2, WAIT);
                first.release();
                second.awaitEntry();
                assertThrows(TimeoutException.class, () -> fresh.get(500, TimeUnit.MILLISECONDS));
                second.release();
                assertEquals(91, fresh.get(10, TimeUnit.SECONDS));
            } finally {
                first.release();
                second.release();
            }
        }
    }

    @Test
    void slowContinuationDoesNotBlockRpcTimeouts(@TempDir Path root) throws Exception {
        var callback = new Gate();
        try (var cluster = cluster(root)) {
            start(cluster);
            try (var client = client(cluster, null)) {
                var command = client.execute(GROUP, new Echo(17));
                first.awaitEntry();
                var completed = command.thenAccept(value -> callback.block());
                first.release();
                callback.awaitEntry();
                try {
                    var pending = client.execute(GROUP, new Echo(91), Duration.ofSeconds(2));
                    second.awaitEntry();
                    assertUnknown(pending.toCompletableFuture());
                } finally {
                    callback.release();
                    second.release();
                }
                completed.toCompletableFuture().get(10, TimeUnit.SECONDS);
            } finally {
                callback.release();
                first.release();
                second.release();
            }
        }
    }

    private static void assertUnknown(CompletableFuture<Integer> result) {
        var error = assertThrows(ExecutionException.class, () -> result.get(6, TimeUnit.SECONDS));
        assertEquals(WriteStatus.UNKNOWN_OUTCOME,
                assertInstanceOf(WriteFailure.class, error.getCause()).status());
    }

    private ClusterHarness cluster(Path root) throws Exception {
        var election = new ElectionConfig(
                Duration.ofMillis(420), Duration.ofMillis(800), Duration.ofMillis(90));
        return ClusterHarness.typed(root, 3, election, List.of(GROUP),
                (id, group) -> new Machine(id), new DefaultCommandCodec(), TypedWriteSettings.defaults());
    }

    private int start(ClusterHarness cluster) throws Exception {
        cluster.startAll();
        cluster.await(() -> cluster.leaderIndex(GROUP) >= 0, WAIT);
        int index = cluster.leaderIndex(GROUP);
        leader = cluster.id(index);
        return index;
    }

    private HyperRaftClient client(ClusterHarness cluster, Endpoint reply) {
        return HyperRaftClient.builder()
                .replyEndpoint(reply)
                .clusterId(ClusterHarness.CLUSTER)
                .discovery(cluster.discovery())
                .transport(new AeronTransportConfig(cluster.aeronDirectory(), 2001, 2048, 2000, false))
                .bootstrapNodes(List.of(leader))
                .writeRetryPolicy(WriteRetryPolicy.NONE)
                .defaultTimeout(WAIT)
                .build();
    }

    public record Echo(int number) implements Command<Integer> {
    }

    private final class Machine implements StateMachine {
        private final NodeId id;

        Machine(NodeId id) {
            this.id = id;
        }

        @Override
        @SuppressWarnings("unchecked")
        public <R> R apply(Command<R> command) {
            int value = ((Echo) command).number();
            if (id.equals(leader)) {
                (value == 17 ? first : second).block();
            }
            return (R) Integer.valueOf(value);
        }

        @Override
        public <R> R query(Query<R> query) {
            throw new UnsupportedOperationException();
        }
    }

    private static final class Gate {
        private final CountDownLatch entered = new CountDownLatch(1);
        private final CountDownLatch open = new CountDownLatch(1);

        void block() {
            entered.countDown();
            try {
                assertTrue(open.await(25, TimeUnit.SECONDS));
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(interrupted);
            }
        }

        void awaitEntry() throws InterruptedException {
            assertTrue(entered.await(15, TimeUnit.SECONDS));
        }

        void release() {
            open.countDown();
        }
    }
}

package io.hyperraft.integration;

import io.hyperraft.client.HyperRaftClient;
import io.hyperraft.client.WriteFailure;
import io.hyperraft.client.WriteRetryPolicy;
import io.hyperraft.core.command.Command;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.query.Query;
import io.hyperraft.core.state.StateMachine;
import io.hyperraft.runtime.config.ElectionConfig;
import io.hyperraft.server.config.TypedWriteSettings;
import io.hyperraft.transport.aeron.config.AeronTransportConfig;
import io.hyperraft.transport.codec.CommandCodec;
import io.hyperraft.transport.codec.DefaultCommandCodec;
import io.hyperraft.transport.rpc.WriteStatus;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class TypedBusinessResultIntegrationTest {
    private static final GroupId GROUP = new GroupId("business-result");
    private static final Duration WAIT = Duration.ofSeconds(20);

    record Decide(boolean accept) implements Command<Decision> {
    }

    record Decision(boolean accepted, long acceptedCount) {
    }

    record Blob(int length) implements Command<byte[]> {
    }

    private static final class Business implements StateMachine {
        private volatile long accepted;
        private volatile int applied;

        @Override
        @SuppressWarnings("unchecked")
        public <R> R apply(Command<R> command) {
            applied++;
            if (command instanceof Decide decide) {
                if (decide.accept()) {
                    accepted++;
                }
                return (R) new Decision(decide.accept(), accepted);
            }
            if (command instanceof Blob blob) {
                return (R) new byte[blob.length()];
            }
            throw new IllegalArgumentException("unknown business command");
        }

        @Override
        public <R> R query(Query<R> query) {
            throw new UnsupportedOperationException("write result is not fetched by Query");
        }
    }

    @Test
    void threeReplicasApplyAndOnlyLocalWaitingLeaderEncodesBusinessRejection(@TempDir Path root)
            throws Exception {
        var machines = new ConcurrentHashMap<String, Business>();
        var encodes = new AtomicInteger();
        CommandCodec codec = counting(encodes);
        try (var cluster = cluster(root, 3, machines, codec)) {
            cluster.startAll();
            int leader = leader(cluster);
            try (var client = client(cluster, leader, codec, WriteRetryPolicy.NONE)) {
                assertEquals(new Decision(true, 1), client.execute(GROUP, new Decide(true))
                        .toCompletableFuture().get(20, TimeUnit.SECONDS));
                assertEquals(new Decision(false, 1), client.execute(GROUP, new Decide(false))
                        .toCompletableFuture().get(20, TimeUnit.SECONDS));
            }
            cluster.await(() -> machines.values().stream().allMatch(m -> m.applied == 2), WAIT);
            assertEquals(2, encodes.get());
            assertTrue(machines.values().stream().allMatch(m -> m.accepted == 1));
        }
    }

    @Test
    void singleNodeFastApplyCannotBeatResultRegistration(@TempDir Path root) throws Exception {
        var machines = new ConcurrentHashMap<String, Business>();
        var codec = new DefaultCommandCodec();
        try (var cluster = cluster(root, 1, machines, codec)) {
            cluster.startAll();
            try (var client = client(cluster, leader(cluster), codec, WriteRetryPolicy.NONE)) {
                for (long count = 1; count <= 40; count++) {
                    assertEquals(new Decision(true, count), client.execute(GROUP, new Decide(true))
                            .toCompletableFuture().get(20, TimeUnit.SECONDS));
                }
            }
        }
    }

    @Test
    void oversizeResultFailsResponseWithoutFailingOrRepeatingBusinessApply(@TempDir Path root)
            throws Exception {
        var machines = new ConcurrentHashMap<String, Business>();
        var codec = new DefaultCommandCodec();
        try (var cluster = cluster(root, 3, machines, codec)) {
            cluster.startAll();
            int leader = leader(cluster);
            try (var client = client(cluster, leader, codec, WriteRetryPolicy.NONE)) {
                var failure = assertThrows(ExecutionException.class, () -> client.execute(GROUP, new Blob(32_768))
                        .toCompletableFuture().get(20, TimeUnit.SECONDS));
                assertEquals(WriteStatus.RESULT_ENCODE_FAILED, ((WriteFailure) failure.getCause()).status());
                assertEquals(new Decision(true, 1), client.execute(GROUP, new Decide(true))
                        .toCompletableFuture().get(20, TimeUnit.SECONDS));
            }
            cluster.await(() -> machines.values().stream().allMatch(m -> m.applied == 2), WAIT);
        }
    }

    @Test
    void noRetryReturnsFollowerRejectionWithoutAppending(@TempDir Path root) throws Exception {
        var machines = new ConcurrentHashMap<String, Business>();
        var codec = new DefaultCommandCodec();
        try (var cluster = cluster(root, 3, machines, codec)) {
            cluster.startAll();
            int follower = (leader(cluster) + 1) % 3;
            try (var client = client(cluster, follower, codec, WriteRetryPolicy.NONE)) {
                var failure = assertThrows(ExecutionException.class, () -> client.execute(GROUP, new Decide(true))
                        .toCompletableFuture().get(20, TimeUnit.SECONDS));
                assertEquals(WriteStatus.NOT_LEADER, ((WriteFailure) failure.getCause()).status());
                assertTrue(machines.values().stream().allMatch(m -> m.applied == 0));
            }
        }
    }

    private ClusterHarness cluster(Path root, int size, ConcurrentHashMap<String, Business> machines,
            CommandCodec codec) {
        return ClusterHarness.typed(root, size,
                new ElectionConfig(Duration.ofMillis(300), Duration.ofMillis(600), Duration.ofMillis(70)),
                List.of(GROUP), (node, group) -> {
                    var machine = new Business();
                    machines.put(node.value(), machine);
                    return machine;
                }, codec, TypedWriteSettings.defaults());
    }

    private int leader(ClusterHarness cluster) {
        cluster.await(() -> cluster.leaderIndex(GROUP) >= 0, WAIT);
        return cluster.leaderIndex(GROUP);
    }

    private HyperRaftClient client(ClusterHarness cluster, int bootstrap, CommandCodec codec,
            WriteRetryPolicy policy) {
        return HyperRaftClient.builder().clusterId(ClusterHarness.CLUSTER).discovery(cluster.discovery())
                .transport(new AeronTransportConfig(cluster.aeronDirectory(), 2001, 2048, 2000, false))
                .bootstrapNodes(List.of(cluster.id(bootstrap))).commandCodec(codec)
                .writeRetryPolicy(policy).build();
    }

    private CommandCodec counting(AtomicInteger encodes) {
        var defaults = new DefaultCommandCodec();
        return new CommandCodec() {
            public byte[] encode(Command<?> command) {
                return defaults.encode(command);
            }

            public Command<?> decode(byte[] bytes) {
                return defaults.decode(bytes);
            }

            public <R> byte[] encodeResult(Command<R> command, R result) {
                encodes.incrementAndGet();
                return defaults.encodeResult(command, result);
            }
        };
    }
}

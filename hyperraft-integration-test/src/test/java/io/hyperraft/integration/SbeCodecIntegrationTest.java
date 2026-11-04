package io.hyperraft.integration;

import static org.junit.jupiter.api.Assertions.*;

import io.hyperraft.client.HyperRaftClient;
import io.hyperraft.client.QueryFailure;
import io.hyperraft.client.WriteRetryPolicy;
import io.hyperraft.core.command.Command;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.query.Query;
import io.hyperraft.core.query.ReadConsistency;
import io.hyperraft.core.state.StateMachine;
import io.hyperraft.runtime.config.ElectionConfig;
import io.hyperraft.transport.aeron.config.AeronTransportConfig;
import io.hyperraft.transport.codec.CodecFormat;
import io.hyperraft.transport.codec.sbe.example.AccountMessages.Balance;
import io.hyperraft.transport.codec.sbe.example.AccountMessages.Credit;
import io.hyperraft.transport.codec.sbe.example.AccountMessages.Echo;
import io.hyperraft.transport.codec.sbe.example.AccountMessages.Receipt;
import io.hyperraft.transport.rpc.QueryStatus;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * Exercises identical business semantics over real Aeron with both codec strategies.
 */
class SbeCodecIntegrationTest {
    private static final GroupId GROUP = new GroupId("dual-codec-account");
    private static final Duration WAIT = Duration.ofSeconds(20);

    @ParameterizedTest
    @EnumSource(CodecFormat.class)
    void typedResultsReadsFailoverAndDurableReplay(CodecFormat encoding, @TempDir Path root)
            throws Exception {
        Map<NodeId, Account> accounts = new ConcurrentHashMap<>();
        try (var cluster = cluster(root, accounts, encoding)) {
            cluster.startAll();
            int firstLeader = awaitLeader(cluster);
            try (var client = client(cluster, firstLeader, encoding)) {
                assertEquals(new Receipt(9, "首笔🙂"), write(client, new Credit(9, "首笔🙂")));
                assertEquals(new Receipt(7, "调整"), write(client, new Credit(-2, "调整")));
                assertEquals(new Receipt(7, "调整"), read(client));
                byte[] body = {0, 1, -1, 42};
                assertArrayEquals(body, client.query(GROUP, new Echo(body))
                        .toCompletableFuture().get(20, TimeUnit.SECONDS));
            }
            awaitState(cluster, accounts, 7, 2);
            int follower = (firstLeader + 1) % 3;
            try (var client = client(cluster, follower, encoding)) {
                assertEquals(new Receipt(7, "调整"), client.query(GROUP, new Balance(), ReadConsistency.LOCAL)
                        .toCompletableFuture().get(20, TimeUnit.SECONDS));
            }

            cluster.stop(firstLeader);
            int secondLeader = awaitLeader(cluster);
            assertNotEquals(firstLeader, secondLeader);
            try (var client = client(cluster, secondLeader, encoding)) {
                assertEquals(new Receipt(7, "调整"), read(client));
                assertEquals(new Receipt(12, "切换后"), write(client, new Credit(5, "切换后")));
            }
            cluster.start(firstLeader);
            awaitState(cluster, accounts, 12, 3);

            Map<NodeId, Account> previous = Map.copyOf(accounts);
            for (int i = 0; i < 3; i++) {
                cluster.stop(i);
            }
            cluster.startAll();
            int recoveredLeader = awaitLeader(cluster);
            awaitState(cluster, accounts, 12, 3);
            for (int i = 0; i < 3; i++) {
                assertNotSame(previous.get(cluster.id(i)), accounts.get(cluster.id(i)));
            }
            try (var client = client(cluster, recoveredLeader, encoding)) {
                assertEquals(new Receipt(12, "切换后"), read(client));
                assertEquals(new Receipt(13, "重启后"), write(client, new Credit(1, "重启后")));
            }
            awaitState(cluster, accounts, 13, 4);
        }
    }

    @ParameterizedTest
    @EnumSource(CodecFormat.class)
    void noQuorumPreservesReadTimeoutAndLocalReadSemantics(CodecFormat encoding, @TempDir Path root)
            throws Exception {
        Map<NodeId, Account> accounts = new ConcurrentHashMap<>();
        try (var cluster = cluster(root, accounts, encoding)) {
            cluster.startAll();
            int leader = awaitLeader(cluster);
            try (var client = client(cluster, leader, encoding)) {
                assertEquals(new Receipt(3, "quorum"), write(client, new Credit(3, "quorum")));
                awaitState(cluster, accounts, 3, 1);
                for (int i = 0; i < 3; i++) {
                    if (i != leader) {
                        cluster.stop(i);
                    }
                }
                var failure = assertThrows(ExecutionException.class, () -> client.query(
                        GROUP, new Balance(), ReadConsistency.LINEARIZABLE, Duration.ofMillis(500))
                        .toCompletableFuture().get(10, TimeUnit.SECONDS));
                assertEquals(QueryStatus.TIMEOUT, assertInstanceOf(QueryFailure.class, failure.getCause()).status());
                assertEquals(new Receipt(3, "quorum"), client.query(GROUP, new Balance(), ReadConsistency.LOCAL)
                        .toCompletableFuture().get(20, TimeUnit.SECONDS));
                cluster.await(() -> cluster.server(leader).pendingReads(GROUP) == 0, WAIT);
            }
        }
    }

    private ClusterHarness cluster(Path root, Map<NodeId, Account> accounts, CodecFormat encoding) {
        return ClusterHarness.configuredCodec(root, 3,
                new ElectionConfig(Duration.ofMillis(300), Duration.ofMillis(600), Duration.ofMillis(70)),
                List.of(GROUP), (node, group) -> {
                    var account = new Account();
                    accounts.put(node, account);
                    return account;
                }, encoding);
    }

    private HyperRaftClient client(ClusterHarness cluster, int node, CodecFormat encoding) {
        try (var endpoints = new ReservedEndpoints()) {
            NodeId lease = new NodeId("sbe-client-reply");
            Endpoint reply = new Endpoint("127.0.0.1", endpoints.reserve(lease));
            // Keep the reply listener outside Aeron's ephemeral publication range.
            endpoints.release(lease);
            return HyperRaftClient.builder()
                    .replyEndpoint(reply)
                    .clusterId(ClusterHarness.CLUSTER)
                    .discovery(cluster.discovery())
                    .transport(new AeronTransportConfig(cluster.aeronDirectory(), 2001, 2048, 2000, false))
                    .bootstrapNodes(List.of(cluster.id(node)))
                    .codec(encoding)
                    .writeRetryPolicy(WriteRetryPolicy.NONE)
                    .build();
        }
    }

    private int awaitLeader(ClusterHarness cluster) {
        cluster.await(() -> cluster.leaderIndex(GROUP) >= 0, WAIT);
        return cluster.leaderIndex(GROUP);
    }

    private Receipt write(HyperRaftClient client, Credit command) throws Exception {
        return client.execute(GROUP, command).toCompletableFuture().get(20, TimeUnit.SECONDS);
    }

    private Receipt read(HyperRaftClient client) throws Exception {
        return client.query(GROUP, new Balance()).toCompletableFuture().get(20, TimeUnit.SECONDS);
    }

    private void awaitState(ClusterHarness cluster, Map<NodeId, Account> accounts, long balance, int count) {
        cluster.await(() -> accounts.size() == 3 && accounts.values().stream()
                .allMatch(account -> account.state.balance() == balance && account.applies == count), WAIT);
    }

    /**
     * Owns deterministic business state with no awareness of either codec implementation.
     */
    private static final class Account implements StateMachine {
        private volatile Receipt state = new Receipt(0, "");
        private volatile int applies;

        @Override
        @SuppressWarnings("unchecked")
        public <R> R apply(Command<R> command) {
            if (!(command instanceof Credit credit)) {
                throw new IllegalArgumentException("unknown account command");
            }
            state = new Receipt(state.balance() + credit.amount(), credit.memo());
            applies++;
            return (R) state;
        }

        @Override
        @SuppressWarnings("unchecked")
        public <R> R query(Query<R> query) {
            if (query instanceof Balance) {
                return (R) state;
            }
            if (query instanceof Echo echo) {
                return (R) echo.body().clone();
            }
            throw new IllegalArgumentException("unknown account query");
        }
    }
}

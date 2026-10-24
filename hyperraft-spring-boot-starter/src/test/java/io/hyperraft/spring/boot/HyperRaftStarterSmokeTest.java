package io.hyperraft.spring.boot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.hyperraft.consensus.leadership.ReplicaRole;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.command.Command;
import io.hyperraft.core.state.StateMachine;
import io.hyperraft.server.HyperRaftServer;
import io.hyperraft.transport.codec.DefaultCommandCodec;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;

class HyperRaftStarterSmokeTest {
    @Test
    void configurationStartsAndStopsOneFollowerReplica(@TempDir Path temporary) {
        String aeronDirectory = temporary.resolve("aeron").toString();
        SpringApplication application = new SpringApplication(TestApplication.class);
        application.setWebApplicationType(WebApplicationType.NONE);
        application.setDefaultProperties(Map.of(
                "hyperraft.cluster.id", "test-cluster",
                "hyperraft.node.id", "node-1",
                "hyperraft.node.endpoint", "127.0.0.1:19001",
                "hyperraft.group-id", "election-test",
                "hyperraft.storage.directory", temporary.resolve("storage").toString(),
                "hyperraft.transport.aeron-directory", aeronDirectory,
                "hyperraft.peers[node-1]", "aeron:udp?endpoint=127.0.0.1:19001",
                "hyperraft.peers[node-2]", "aeron:udp?endpoint=127.0.0.1:19002",
                "hyperraft.peers[node-3]", "aeron:udp?endpoint=127.0.0.1:19003"));

        HyperRaftServer server;
        try (ConfigurableApplicationContext context = application.run()) {
            server = context.getBean(HyperRaftServer.class);
            assertTrue(server.running());
            assertTrue(server.replica().running());
            assertEquals(ReplicaRole.FOLLOWER, server.replica().role());
            assertEquals(3, server.config().membership().configuration().participants().size());
        }
        assertFalse(server.running());
    }

    @Test
    void configurationStartsAndStopsTwoGroupsWithTheirOwnVoters(@TempDir Path temporary) {
        SpringApplication application = new SpringApplication(TestApplication.class);
        application.setWebApplicationType(WebApplicationType.NONE);
        application.setDefaultProperties(Map.ofEntries(
                Map.entry("hyperraft.cluster.id", "test-cluster"),
                Map.entry("hyperraft.node.id", "node-1"),
                Map.entry("hyperraft.node.endpoint", "127.0.0.1:19101"),
                Map.entry("hyperraft.groups[0].group-id", "account-a"),
                Map.entry("hyperraft.groups[0].voters[0]", "node-1"),
                Map.entry("hyperraft.groups[0].voters[1]", "node-2"),
                Map.entry("hyperraft.groups[0].voters[2]", "node-3"),
                Map.entry("hyperraft.groups[1].group-id", "account-b"),
                Map.entry("hyperraft.groups[1].voters[0]", "node-1"),
                Map.entry("hyperraft.groups[1].voters[1]", "node-2"),
                Map.entry("hyperraft.storage.directory", temporary.resolve("storage").toString()),
                Map.entry("hyperraft.transport.aeron-directory", temporary.resolve("aeron").toString()),
                Map.entry("hyperraft.peers[node-1]", "aeron:udp?endpoint=127.0.0.1:19101"),
                Map.entry("hyperraft.peers[node-2]", "aeron:udp?endpoint=127.0.0.1:19102"),
                Map.entry("hyperraft.peers[node-3]", "aeron:udp?endpoint=127.0.0.1:19103")));

        HyperRaftServer server;
        GroupId a = new GroupId("account-a");
        GroupId b = new GroupId("account-b");
        try (ConfigurableApplicationContext context = application.run()) {
            server = context.getBean(HyperRaftServer.class);
            assertTrue(server.running());
            assertEquals(2, server.replicas().size());
            assertTrue(server.replica(a).running());
            assertTrue(server.replica(b).running());
            assertEquals(3, server.config().groups().get(a).configuration().participants().size());
            assertEquals(2, server.config().groups().get(b).configuration().participants().size());
        }
        assertFalse(server.running());
        assertFalse(server.replica(a).running());
        assertFalse(server.replica(b).running());
    }

    @Test
    void stateMachineBeanUsesDefaultCodecForCommittedApply(@TempDir Path temporary)
            throws Exception {
        SpringApplication application = new SpringApplication(TypedApplication.class);
        application.setWebApplicationType(WebApplicationType.NONE);
        application.setDefaultProperties(Map.of(
                "hyperraft.cluster.id", "typed-cluster",
                "hyperraft.node.id", "node-1",
                "hyperraft.node.endpoint", "127.0.0.1:19201",
                "hyperraft.group-id", "typed-group",
                "hyperraft.storage.directory", temporary.resolve("storage").toString(),
                "hyperraft.transport.aeron-directory", temporary.resolve("aeron").toString(),
                "hyperraft.peers[node-1]", "aeron:udp?endpoint=127.0.0.1:19201"));
        try (ConfigurableApplicationContext context = application.run()) {
            HyperRaftServer server = context.getBean(HyperRaftServer.class);
            CounterMachine machine = (CounterMachine) context.getBean(StateMachine.class);
            waitUntil(() -> server.view().role() == ReplicaRole.LEADER);
            server.append(new GroupId("typed-group"),
                    new DefaultCommandCodec().encode(new Increment(10)))
                    .get(5, TimeUnit.SECONDS);
            waitUntil(() -> machine.value == 10);
            assertEquals(2, server.applyView(new GroupId("typed-group")).appliedIndex());
        }
    }

    private static void waitUntil(java.util.function.BooleanSupplier condition) {
        long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (System.nanoTime() < deadline) {
            if (condition.getAsBoolean()) return;
            LockSupport.parkNanos(Duration.ofMillis(10).toNanos());
        }
        throw new AssertionError("timed out");
    }

    public record Increment(long delta) implements Command<Long> {
    }

    static class CounterMachine implements StateMachine {
        volatile long value;

        @Override
        @SuppressWarnings("unchecked")
        public <R> R apply(Command<R> command) {
            value += ((Increment) command).delta();

            return (R) Long.valueOf(value);
        }

        @Override
        public <R> R query(io.hyperraft.core.query.Query<R> query) {
            throw new UnsupportedOperationException("smoke test does not issue Queries");
        }
    }

    @SpringBootConfiguration
    @EnableAutoConfiguration
    static class TypedApplication {
        @Bean
        StateMachine counterStateMachine() {
            return new CounterMachine();
        }
    }

    @SpringBootConfiguration
    @EnableAutoConfiguration
    static class TestApplication {
    }
}

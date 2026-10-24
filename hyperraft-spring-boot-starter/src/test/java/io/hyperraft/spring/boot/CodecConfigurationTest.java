package io.hyperraft.spring.boot;

import static org.junit.jupiter.api.Assertions.*;

import io.hyperraft.client.HyperRaftClient;
import io.hyperraft.consensus.leadership.ReplicaRole;
import io.hyperraft.core.command.Command;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.query.Query;
import io.hyperraft.core.state.StateMachine;
import io.hyperraft.server.HyperRaftServer;
import io.hyperraft.transport.aeron.config.AeronTransportConfig;
import io.hyperraft.transport.codec.CodecFormat;
import io.hyperraft.transport.codec.CommandCodec;
import io.hyperraft.transport.codec.DefaultCommandCodec;
import io.hyperraft.transport.codec.sbe.example.AccountMessages.Balance;
import io.hyperraft.transport.codec.sbe.example.AccountMessages.Credit;
import io.hyperraft.transport.codec.sbe.example.AccountMessages.Receipt;
import java.net.DatagramSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.context.annotation.Bean;

/**
 * Proves external property binding selects both real RPC paths and fails before storage on errors.
 */
class CodecConfigurationTest {
    private static final GroupId GROUP = new GroupId("account");

    @ParameterizedTest
    @CsvSource({"record,properties", "sbe,properties", "record,yaml", "sbe,yaml"})
    void propertyControlsCommandQueryAndResults(String codec, String extension, @TempDir Path root)
            throws Exception {
        var application = application(root, TypedApplication.class);
        Path file = Files.writeString(root.resolve("application." + extension),
                extension.equals("yaml") ? "hyperraft:\n  codec: " + codec + "\n"
                        : "hyperraft.codec=" + codec + "\n");
        HyperRaftServer server;
        try (var context = application.run("--spring.config.additional-location=" + file.toUri())) {
            server = context.getBean(HyperRaftServer.class);
            var properties = context.getBean(HyperRaftProperties.class);
            assertEquals(CodecFormat.valueOf(codec.toUpperCase(java.util.Locale.ROOT)), server.config().codec());
            awaitLeader(server);
            var transport = (AeronTransportConfig) server.config().transport();
            try (var client = HyperRaftClient.builder()
                    .clusterId(server.config().clusterId())
                    .discovery(server.config().discovery())
                    .transport(new AeronTransportConfig(transport.directory(), 2001, 2048, 2000, false))
                    .codec(properties.getCodec())
                    .build()) {
                var expected = new Receipt(7, "启动配置🙂");
                assertEquals(expected, client.execute(GROUP, new Credit(7, "启动配置🙂"))
                        .toCompletableFuture().get(10, TimeUnit.SECONDS));
                assertEquals(expected, client.query(GROUP, new Balance())
                        .toCompletableFuture().get(10, TimeUnit.SECONDS));
            }
        }
        assertFalse(server.running());
    }

    @Test
    void governanceEnrollmentSurvivesRestartAndRejectsMissingAuthority(@TempDir Path root) throws Exception {
        var authority = java.util.UUID.randomUUID();
        try (var context = application(root, TypedApplication.class).run(
                "--hyperraft.governance.authority-id=" + authority, "--hyperraft.governance.initialize=true")) {
            var server = context.getBean(HyperRaftServer.class);
            awaitLeader(server);
            assertEquals(authority, server.config().governance().authorityId());
            assertEquals(authority, server.governance().observe(GROUP, java.util.UUID.randomUUID(), null).authorityId());
            assertThrows(Exception.class, () -> server.addLearner(GROUP,
                    server.config().node().nodeId()).get(5, TimeUnit.SECONDS));
        }
        try (var context = application(root, TypedApplication.class).run(
                "--hyperraft.governance.authority-id=" + authority)) {
            assertEquals(authority, context.getBean(HyperRaftServer.class).config().governance().authorityId());
        }
        assertThrows(RuntimeException.class, () -> application(root, TypedApplication.class).run());
    }

    @Test
    void invalidValueFailsBeforeOpeningStorage(@TempDir Path root) throws Exception {
        assertThrows(RuntimeException.class,
                () -> application(root, TypedApplication.class).run("--hyperraft.codec=typo"));
        assertFalse(Files.exists(root.resolve("storage")));
    }

    @Test
    void sbeAndExplicitBeanConflictFailsBeforeOpeningStorage(@TempDir Path root) throws Exception {
        var failure = assertThrows(RuntimeException.class,
                () -> application(root, ConflictingApplication.class).run("--hyperraft.codec=sbe"));
        assertTrue(rootCause(failure).getMessage().contains("overrides"));
        assertFalse(Files.exists(root.resolve("storage")));
    }

    @Test
    void sbeWithoutBusinessStateMachineFailsBeforeOpeningStorage(@TempDir Path root) throws Exception {
        var failure = assertThrows(RuntimeException.class,
                () -> application(root, UntypedApplication.class).run("--hyperraft.codec=sbe"));
        assertTrue(rootCause(failure).getMessage().contains("typed StateMachines"));
        assertFalse(Files.exists(root.resolve("storage")));
    }

    private SpringApplication application(Path root, Class<?> source) throws Exception {
        int port;
        try (var socket = new DatagramSocket(0)) {
            port = socket.getLocalPort();
        }
        var application = new SpringApplication(source);
        application.setWebApplicationType(WebApplicationType.NONE);
        application.setDefaultProperties(Map.of(
                "hyperraft.cluster.id", "codec-cluster",
                "hyperraft.node.id", "node-1",
                "hyperraft.node.endpoint", "127.0.0.1:" + port,
                "hyperraft.group-id", GROUP.value(),
                "hyperraft.peers[node-1]", "aeron:udp?endpoint=127.0.0.1:" + port,
                "hyperraft.storage.directory", root.resolve("storage").toString(),
                "hyperraft.transport.aeron-directory", root.resolve("aeron").toString()));
        return application;
    }

    private Throwable rootCause(Throwable failure) {
        while (failure.getCause() != null) {
            failure = failure.getCause();
        }
        return failure;
    }

    private void awaitLeader(HyperRaftServer server) {
        long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        while (System.nanoTime() < deadline) {
            if (server.view().role() == ReplicaRole.LEADER) {
                return;
            }
            LockSupport.parkNanos(Duration.ofMillis(10).toNanos());
        }
        fail("leader was not elected");
    }

    private static final class Account implements StateMachine {
        private Receipt state = new Receipt(0, "");

        @Override
        @SuppressWarnings("unchecked")
        public <R> R apply(Command<R> command) {
            var credit = (Credit) command;
            state = new Receipt(state.balance() + credit.amount(), credit.memo());
            return (R) state;
        }

        @Override
        @SuppressWarnings("unchecked")
        public <R> R query(Query<R> query) {
            return (R) state;
        }
    }

    @SpringBootConfiguration
    @EnableAutoConfiguration
    static class TypedApplication {
        @Bean
        StateMachine account() {
            return new Account();
        }
    }

    @SpringBootConfiguration
    @EnableAutoConfiguration
    static class ConflictingApplication {
        @Bean
        StateMachine account() {
            return new Account();
        }

        @Bean
        CommandCodec commandCodec() {
            return new DefaultCommandCodec();
        }
    }

    @SpringBootConfiguration
    @EnableAutoConfiguration
    static class UntypedApplication {
    }
}

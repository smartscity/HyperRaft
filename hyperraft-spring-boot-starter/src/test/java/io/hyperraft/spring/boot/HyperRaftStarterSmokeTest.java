package io.hyperraft.spring.boot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.hyperraft.consensus.leadership.ReplicaRole;
import io.hyperraft.server.HyperRaftServer;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.context.ConfigurableApplicationContext;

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
            assertEquals(3, server.config().membership().currentMembers().size());
        }
        assertFalse(server.running());
    }

    @SpringBootConfiguration
    @EnableAutoConfiguration
    static class TestApplication {
    }
}

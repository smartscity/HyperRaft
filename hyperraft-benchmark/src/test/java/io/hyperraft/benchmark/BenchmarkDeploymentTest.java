package io.hyperraft.benchmark;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Rejects ambiguous endpoint identities and unbounded deployment configurations.
 */
final class BenchmarkDeploymentTest {
    @TempDir
    Path temporary;

    @Test
    void validatesThreeAndFiveServerDiscovery() throws Exception {
        for (int count : new int[] {3, 5}) {
            BenchmarkDeployment deployment = read(properties(count));
            assertEquals(count, deployment.discovery().registry().nodes().size());
            assertEquals(2, deployment.memberships().size());
        }
    }

    @Test
    void rejectsEndpointOverlapAndWildcardBinding() throws Exception {
        Properties values = properties(3);
        values.setProperty("client.port", "20001");
        assertThrows(IllegalArgumentException.class, () -> read(values));
        values.setProperty("client.port", "21000");
        values.setProperty("node.1.host", "0.0.0.0");
        assertThrows(IllegalArgumentException.class, () -> read(values));
    }

    @Test
    void rejectsUnknownSettingsAndUnsupportedScale() throws Exception {
        Properties values = properties(3);
        values.setProperty("groups", "1000");
        assertThrows(IllegalArgumentException.class, () -> read(values));
        values.setProperty("groups", "2");
        values.setProperty("disableForce", "true");
        assertThrows(IllegalArgumentException.class, () -> read(values));
    }

    private BenchmarkDeployment read(Properties values) throws Exception {
        Path path = temporary.resolve("deployment.properties");
        try (var writer = Files.newBufferedWriter(path)) {
            values.store(writer, "test configuration");
        }
        return BenchmarkDeployment.read(path);
    }

    private Properties properties(int count) {
        Properties values = new Properties();
        values.setProperty("runId", "a".repeat(32));
        values.setProperty("token", "b".repeat(64));
        values.setProperty("root", temporary.toString());
        values.setProperty("nodes", Integer.toString(count));
        values.setProperty("groups", "2");
        values.setProperty("stripes", "2");
        values.setProperty("nodeIndex", "0");
        values.setProperty("lifetimeSeconds", "120");
        values.setProperty("client.host", "127.0.0.1");
        values.setProperty("client.port", "21000");
        for (int index = 1; index <= count; index++) {
            values.setProperty("node." + index + ".host", "127.0.0.1");
            values.setProperty("node." + index + ".port", Integer.toString(20000 + index));
            values.setProperty("node." + index + ".controlPort", Integer.toString(20100 + index));
        }
        return values;
    }
}

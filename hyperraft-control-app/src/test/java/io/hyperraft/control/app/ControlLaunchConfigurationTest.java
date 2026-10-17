package io.hyperraft.control.app;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ControlLaunchConfigurationTest {
    @TempDir
    Path directory;

    @Test
    void boundedDeploymentJsonKeepsSecretsAsEnvironmentNames() throws Exception {
        Path config = directory.resolve("control.json");
        Files.writeString(config, """
                {
                  "clusterId": "cluster",
                  "nodes": [{"id": "n1", "host": "127.0.0.1", "port": 20001}],
                  "groups": ["g1"],
                  "completeGroupInventory": false,
                  "aeron": {"directory": "/tmp/aeron", "peerStreamId": 2001,
                    "outboundCapacity": 256, "sendTimeoutMillis": 1000,
                    "maxPending": 16},
                  "reply": {"host": "127.0.0.1", "port": 20010},
                  "listen": {"host": "127.0.0.1", "port": 8443},
                  "tls": {"keyStore": "/tmp/key.p12",
                    "passwordEnvironment": "CONTROL_TLS_PASSWORD"},
                  "metadataDirectory": "/tmp/control",
                  "keys": [{"principalId": "operator", "role": "OPERATOR",
                    "scopeKind": "CLUSTER", "credentialEnvironment": "CONTROL_KEY"}]
                }
                """);
        ControlLaunchConfiguration loaded = ControlLaunchConfiguration.load(config);
        assertEquals("cluster", loaded.clusterId());
        assertEquals("CONTROL_KEY", loaded.keys().getFirst().credentialEnvironment());
        assertEquals("CONTROL_TLS_PASSWORD", loaded.tls().passwordEnvironment());
        assertEquals(1, loaded.groups().size());
        assertEquals(java.util.Map.of(), loaded.telemetryOrigins());
        String original = Files.readString(config);
        Files.writeString(config, original.replace("\"groups\":", "\"telemetryOrigins\": {\"n1\": \"http://127.0.0.1:9101\"}, \"groups\":"));
        assertEquals("http://127.0.0.1:9101", ControlLaunchConfiguration.load(config).telemetryOrigins().get("n1"));
        Files.writeString(config, original.replace("\"groups\":", "\"telemetryOrigins\": {\"other\": \"http://127.0.0.1:9101\"}, \"groups\":"));
        assertThrows(java.io.IOException.class, () -> ControlLaunchConfiguration.load(config));
    }

    @Test
    void oversizedFileFailsBeforeJsonParsing() throws Exception {
        Path config = directory.resolve("oversized.json");
        Files.write(config, new byte[128 * 1024 + 1]);
        assertThrows(IllegalArgumentException.class,
                () -> ControlLaunchConfiguration.load(config));
    }
}

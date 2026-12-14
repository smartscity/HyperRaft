package io.hyperraft.control.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.hyperraft.control.api.GovernanceConfig;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Exercises the same bounded JSON input used by the standalone Control process.
 */
class MultiCenterConfigurationTest {
    private static final String DEPLOYMENT = """
            {
              "clusterId": "cluster",
              "nodes": [
                {"id":"n1","host":"localhost","port":20001},
                {"id":"n2","host":"localhost","port":20002},
                {"id":"n3","host":"localhost","port":20003},
                {"id":"n4","host":"localhost","port":20004},
                {"id":"n5","host":"localhost","port":20005}
              ],
              "groups":["protected","ordinary"],
              "completeGroupInventory":true,
              "aeron":{"directory":"/tmp/aeron","peerStreamId":2001,"outboundCapacity":256,
                       "sendTimeoutMillis":1000,"maxPending":16},
              "reply":{"host":"localhost","port":20010},
              "listen":{"host":"localhost","port":8443},
              "tls":{"keyStore":"/tmp/key.p12","passwordEnvironment":"TLS_PASSWORD"},
              "metadataDirectory":"/tmp/control",
              "keys":[{"principalId":"ops","role":"OPERATOR","scopeKind":"CLUSTER",
                       "credentialEnvironment":"CONTROL_KEY"}],
              "governance":{"storeId":"04b2a970-b51b-4cd7-86da-af205489f7c9","initialize":false,
                            "maintainedAdminVersionFloor":%d%s}
            }
            """;
    private static final String POLICY = """
            ,"multiCenter":{
              "revision":"rev-1",
              "locations":[
                {"nodeId":"n1","region":"r","zone":"a","host":"h1"},
                {"nodeId":"n2","region":"r","zone":"b","host":"h2"},
                {"nodeId":"n3","region":"r","zone":"c","host":"h3"},
                {"nodeId":"n4","region":"r","zone":"a","host":"h4"},
                {"nodeId":"n5","region":"r","zone":"b","host":"h5"}
              ],
              "groups":[{"groupId":"protected","region":"r","zones":["a","b","c"]}]
            }
            """;

    @TempDir
    Path directory;

    @Test
    void enrollsOnlyNamedGroupsAndUsesPhysicalHostsRatherThanRpcAddresses() throws IOException {
        var config = load(DEPLOYMENT.formatted(7, POLICY));
        var topology = config.governance().multiCenter().topology();
        assertTrue(topology.policy(new GroupId("ordinary")).isEmpty());
        var policy = topology.policy(new GroupId("protected")).orElseThrow();
        assertTrue(policy.covers(Set.of(new NodeId("n1"), new NodeId("n2"), new NodeId("n3"))));
        assertFalse(policy.covers(Set.of(new NodeId("n1"), new NodeId("n2"), new NodeId("n4"))));
        var restored = load(new ObjectMapper().writeValueAsString(config));
        assertEquals(topology.fingerprint(), restored.governance().multiCenter().topology().fingerprint());
    }

    @Test
    void preservesLegacyDeploymentAndConstructorDefaults() throws IOException {
        var governance = load(DEPLOYMENT.formatted(6, "")).governance();
        assertNull(governance.multiCenter());
        assertEquals(new GovernanceConfig(governance.storeId(), false, 6), governance);
        assertNull(load(DEPLOYMENT.formatted(7, ",\"multiCenter\":null")).governance().multiCenter());
    }

    @Test
    void requiresGovernedExecutionAndExactCompleteInventory() {
        String valid = DEPLOYMENT.formatted(7, POLICY);
        for (String invalid : List.of(
                DEPLOYMENT.formatted(6, POLICY),
                valid.replace("\"completeGroupInventory\":true", "\"completeGroupInventory\":false"),
                valid.replace("\"nodeId\":\"n5\"", "\"nodeId\":\"n4\""),
                valid.replace("\"nodeId\":\"n5\"", "\"nodeId\":\"foreign\""),
                valid.replace("\"groupId\":\"protected\"", "\"groupId\":\"foreign\""),
                valid.replace("\"h5\"", "\"h1\""),
                valid.replace("\"a\",\"b\",\"c\"", "\"a\",\"b\",\"c\",\"a\""),
                valid.replace("\"a\",\"b\",\"c\"", "\"a\",\"b\",\"d\""))) {
            assertThrows(IOException.class, () -> load(invalid), invalid);
        }
    }

    @Test
    void rejectsAmbiguousOrIncompletePolicyDefinitions() {
        String valid = DEPLOYMENT.formatted(7, POLICY);
        String group = "{\"groupId\":\"protected\",\"region\":\"r\",\"zones\":[\"a\",\"b\",\"c\"]}";
        for (String invalid : List.of(
                valid.replace(group, group + "," + group),
                valid.replace(group, ""),
                valid.replace("\"revision\":\"rev-1\",", ""),
                valid.replace("\"revision\"", "\"unsupported\""),
                valid.replace("\"revision\"", "\"revision\":\"old\",\"revision\""),
                DEPLOYMENT.formatted(7, POLICY + ",\"multiCenter\":null"),
                valid + "{}")) {
            assertThrows(IOException.class, () -> load(invalid), invalid);
        }
    }

    private ControlLaunchConfiguration load(String json) throws IOException {
        Path config = Files.writeString(directory.resolve("control.json"), json);
        return ControlLaunchConfiguration.load(config);
    }
}

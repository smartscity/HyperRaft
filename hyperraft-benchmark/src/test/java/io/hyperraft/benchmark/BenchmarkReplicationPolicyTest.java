package io.hyperraft.benchmark;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.alipay.sofa.jraft.option.RaftOptions;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * Verifies the requested and native replication settings without timing a workload.
 */
@ResourceLock(Resources.SYSTEM_PROPERTIES)
class BenchmarkReplicationPolicyTest {
    private static final String MODE = "benchmark.replication.windowAlignment";
    private static final String WINDOW = "benchmark.replication.requests";
    private static final String ALIGN = "benchmark.alignJraft";
    private static final String ENTRIES = "benchmark.append.entries";
    private final Map<String, String> saved = new HashMap<>();

    @BeforeEach
    void isolate() {
        for (String key : List.of(MODE, WINDOW, ALIGN, ENTRIES)) {
            String previous = System.clearProperty(key);
            if (previous != null) {
                saved.put(key, previous);
            }
        }
    }

    @AfterEach
    void restore() {
        for (String key : List.of(MODE, WINDOW, ALIGN, ENTRIES)) {
            System.clearProperty(key);
        }
        saved.forEach(System::setProperty);
    }

    @Test
    void historicalModeRetainsNativeDefaultsAndConfiguredAlignment() {
        var legacy = BenchmarkReplicationPolicy.configured();
        var raft = new RaftOptions();
        int defaultWindow = raft.getMaxReplicatorInflightMsgs();
        int defaultBody = raft.getMaxBodySize();
        legacy.configureJraft(raft);
        assertEquals(defaultWindow, raft.getMaxReplicatorInflightMsgs());
        assertEquals("LEGACY_CONFIGURED", legacy.jraft(raft).get("mode"));
        assertEquals("UNKNOWN", legacy.hyperraft(1, 49152).get("requestedEffectiveWindow"));

        System.setProperty(ALIGN, "true");
        System.setProperty(WINDOW, "4");
        var configured = BenchmarkReplicationPolicy.configured();
        configured.configureJraft(raft);
        assertEquals(4, raft.getMaxReplicatorInflightMsgs());
        assertEquals(5, configured.jraft(raft).get("sourceDerivedDataWindow"));
        assertEquals(defaultBody, raft.getMaxBodySize());
        assertEquals(49152, raft.getMaxByteCountPerRpc());
    }

    @Test
    void rejectsInvalidRequestsAndUnalignedEffectiveJraft() {
        for (String invalid : List.of("", "invalid", "0", "-1", "3", "9", "2147483648")) {
            System.setProperty(WINDOW, invalid);
            assertThrows(IllegalArgumentException.class, BenchmarkReplicationPolicy::configured);
        }
        System.setProperty(WINDOW, "1");
        System.setProperty(MODE, "unknown");
        assertThrows(IllegalArgumentException.class, BenchmarkReplicationPolicy::configured);
        System.setProperty(MODE, "EFFECTIVE_V1");
        assertThrows(IllegalArgumentException.class, BenchmarkReplicationPolicy::configured);
        System.setProperty(WINDOW, "2");
        var policy = BenchmarkReplicationPolicy.configured();
        assertThrows(IllegalArgumentException.class, () -> policy.configureJraft(new RaftOptions()));
        System.setProperty(ALIGN, "invalid");
        assertThrows(IllegalArgumentException.class, BenchmarkReplicationPolicy::configured);
        System.setProperty(ALIGN, "true");
        System.setProperty(ENTRIES, "33");
        assertThrows(IllegalArgumentException.class, BenchmarkReplicationPolicy::configured);
    }

    @Test
    void distinguishesAppendAggregationFromSnapshotCopyAndRejectsDrift() {
        var policy = new BenchmarkReplicationPolicy(
                BenchmarkReplicationPolicy.Alignment.EFFECTIVE_V1, 2, 32, true);
        var raft = new RaftOptions();
        policy.configureJraft(raft);
        raft.setMaxByteCountPerRpc(1024);
        assertEquals(49152, policy.jraft(raft).get("appendBodyThreshold"));
        assertEquals(1024, policy.jraft(raft).get("snapshotCopyByteLimit"));
        raft.setMaxBodySize(1024);
        assertThrows(IllegalStateException.class, () -> policy.jraft(raft));
        assertThrows(IllegalStateException.class, () -> policy.hyperraft(1, 49152));
        assertThrows(IllegalStateException.class, () -> policy.hyperraft(2, 49152));
    }

    @ParameterizedTest
    @EnumSource(BenchmarkEngine.class)
    @Timeout(120)
    void nativeFleetReportsStartupOptionsWithoutClaimingObservedOccupancy(
            BenchmarkEngine engine, @TempDir Path root) {
        System.setProperty(MODE, "EFFECTIVE_V1");
        System.setProperty(WINDOW, "2");
        System.setProperty(ALIGN, "true");
        try (var fleet = MatrixAccountFleet.open(engine, root, 1, 29)) {
            System.clearProperty(MODE);
            System.clearProperty(WINDOW);
            System.clearProperty(ALIGN);
            var settings = fleet.nativeSettings();
            if (engine == BenchmarkEngine.HYPERRAFT) {
                assertEquals(2, settings.get("replicationWindowRequested"));
                var policies = (List<?>) settings.get("replicationPolicy");
                assertEquals(3, policies.size());
                for (Object item : policies) {
                    var policy = (Map<?, ?>) item;
                    assertEffective(policy, 2);
                    assertEquals(98304, policy.get("nativeInflightByteBudget"));
                }
            } else {
                assertEquals(1, settings.get("maxReplicatorInflightMsgs"));
                assertEquals(49152, settings.get("maxBodySize"));
                assertEquals(true, settings.get("sync"));
                assertEquals(true, settings.get("syncMeta"));
                var policy = (Map<?, ?>) settings.get("replicationPolicy");
                assertEffective(policy, 1);
                assertEquals(49152, policy.get("appendBodyThreshold"));
                assertEquals(49152, policy.get("snapshotCopyByteLimit"));
            }
        }
    }

    private static void assertEffective(Map<?, ?> policy, int nativeWindow) {
        assertEquals("EFFECTIVE_V1", policy.get("mode"));
        assertEquals(2, policy.get("requestedEffectiveWindow"));
        assertEquals(nativeWindow, policy.get("nativeConfiguredWindow"));
        assertEquals(2, policy.get("sourceDerivedDataWindow"));
        assertEquals("NOT_MEASURED_IN_CASE", policy.get("observedDataWindow"));
    }
}

package io.hyperraft.benchmark;

import com.alipay.sofa.jraft.option.RaftOptions;
import java.util.Map;

/**
 * Selects the explicit effective-window comparison without changing historical defaults.
 *
 * <p>JRaft 1.4.1 admits another data RPC while its in-flight count equals the
 * configured value. The new comparison therefore requests two effective slots
 * and configures JRaft with one. Source-derived bounds are configuration evidence;
 * the separate native hold-ACK fixture must prove actual saturation and recovery.
 */
final class BenchmarkReplicationPolicy {
    static final String EFFECTIVE = "EFFECTIVE_V1";

    private BenchmarkReplicationPolicy() {
    }

    static boolean effectiveAlignment() {
        String mode = System.getProperty("benchmark.replication.windowAlignment", "LEGACY_CONFIGURED");
        if (!mode.equals("LEGACY_CONFIGURED") && !mode.equals(EFFECTIVE)) {
            throw new IllegalArgumentException("unknown benchmark replication alignment");
        }
        if (mode.equals(EFFECTIVE) && Integer.getInteger("benchmark.replication.requests", 1) != 2) {
            throw new IllegalArgumentException("effective comparison requires two requested data slots");
        }
        return mode.equals(EFFECTIVE);
    }

    static void alignJraft(RaftOptions raft) {
        boolean effective = effectiveAlignment();
        raft.setMaxReplicatorInflightMsgs(effective ? 1 : Integer.getInteger("benchmark.replication.requests", 1));
        if (effective) {
            // This controls AppendEntries data aggregation. maxByteCountPerRpc is a snapshot-copy setting.
            raft.setMaxBodySize(49152);
        }
    }

    static Map<String, Object> hyperraft(int configuredRequests, int configuredBytes) {
        boolean effective = effectiveAlignment();
        return Map.of("mode", effective ? EFFECTIVE : "LEGACY_CONFIGURED",
                "requestedEffectiveWindow", effective ? 2 : "UNKNOWN",
                "nativeConfiguredWindow", configuredRequests,
                "sourceDerivedDataWindow", configuredRequests,
                "nativeInflightByteBudget", configuredBytes,
                "observedDataWindow", "NOT_MEASURED_IN_CASE");
    }

    static Map<String, Object> jraft(RaftOptions raft) {
        boolean effective = effectiveAlignment();
        return Map.of("mode", effective ? EFFECTIVE : "LEGACY_CONFIGURED",
                "requestedEffectiveWindow", effective ? 2 : "UNKNOWN",
                "nativeConfiguredWindow", raft.getMaxReplicatorInflightMsgs(),
                "sourceDerivedDataWindow", raft.getMaxReplicatorInflightMsgs() + 1,
                "appendBodyThreshold", raft.getMaxBodySize(),
                "appendBodyThresholdScope", "data bytes checked before adding the next entry; not a hard wire-byte limit",
                "snapshotCopyByteLimit", raft.getMaxByteCountPerRpc(),
                "observedDataWindow", "NOT_MEASURED_IN_CASE");
    }
}

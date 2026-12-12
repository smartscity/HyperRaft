package io.hyperraft.benchmark;

import com.alipay.sofa.jraft.option.RaftOptions;
import java.util.Map;

/**
 * Captures the comparison requested at startup and labels native configuration
 * separately from derived limits and measured occupancy.
 *
 * <p>In JRaft 1.4.1, Replicator.getNextSendIndex permits another data RPC
 * when the outstanding count equals the configured maximum. The effective
 * two-slot comparison therefore configures one on JRaft and two on HyperRaft.
 */
record BenchmarkReplicationPolicy(Alignment alignment, int requests, int appendEntries,
                                  boolean alignJraft) {
    static final int APPEND_BYTES = 48 * 1024;

    enum Alignment {
        LEGACY_CONFIGURED,
        EFFECTIVE_V1
    }

    BenchmarkReplicationPolicy {
        if (requests != 1 && requests != 2 && requests != 4 && requests != 8) {
            throw new IllegalArgumentException("unsupported replication window");
        }
        if (alignment == Alignment.EFFECTIVE_V1 && requests != 2) {
            throw new IllegalArgumentException("effective alignment requires two requested data slots");
        }
        if (appendEntries < 1 || appendEntries > 32) {
            throw new IllegalArgumentException("invalid append entry limit");
        }
    }

    /**
     * Rejects malformed properties before opening a fleet. Default behavior
     * remains the historical configured-window comparison.
     */
    static BenchmarkReplicationPolicy configured() {
        String align = System.getProperty("benchmark.alignJraft", "false");
        if (!align.equalsIgnoreCase("true") && !align.equalsIgnoreCase("false")) {
            throw new IllegalArgumentException("invalid benchmark.alignJraft");
        }
        return new BenchmarkReplicationPolicy(Alignment.valueOf(System.getProperty(
                "benchmark.replication.windowAlignment", Alignment.LEGACY_CONFIGURED.name())),
                Integer.parseInt(System.getProperty("benchmark.replication.requests", "1")),
                Integer.parseInt(System.getProperty("benchmark.append.entries", "32")),
                Boolean.parseBoolean(align));
    }

    /**
     * Applies benchmark-only settings. The snapshot copy limit retains its
     * historical value. Append aggregation uses the independent body threshold.
     */
    void configureJraft(RaftOptions raft) {
        if (!alignJraft) {
            if (alignment == Alignment.EFFECTIVE_V1) {
                throw new IllegalArgumentException("effective JRaft alignment requires benchmark.alignJraft=true");
            }
            return;
        }
        raft.setReplicatorPipeline(true);
        raft.setMaxReplicatorInflightMsgs(alignment == Alignment.EFFECTIVE_V1 ? 1 : requests);
        raft.setMaxEntriesSize(appendEntries);
        raft.setMaxByteCountPerRpc(49152);
        raft.setApplyBatch(32);
        if (alignment == Alignment.EFFECTIVE_V1) {
            raft.setMaxBodySize(APPEND_BYTES);
        }
    }

    Map<String, Object> hyperraft(int configuredRequests, int configuredBytes) {
        if (configuredRequests != requests || configuredBytes != requests * APPEND_BYTES) {
            throw new IllegalStateException("HyperRaft native replication settings differ from request");
        }
        return Map.of("mode", alignment.name(),
                "requestedEffectiveWindow", requestedEffectiveWindow(),
                "nativeConfiguredWindow", configuredRequests,
                "sourceDerivedDataWindow", configuredRequests,
                "nativeInflightByteBudget", configuredBytes,
                "observedDataWindow", "NOT_MEASURED_IN_CASE");
    }

    Map<String, Object> jraft(RaftOptions raft) {
        int configured = raft.getMaxReplicatorInflightMsgs();
        if (alignment == Alignment.EFFECTIVE_V1 && (!alignJraft || configured != 1
                || !raft.isReplicatorPipeline() || raft.getMaxBodySize() != APPEND_BYTES
                || raft.getMaxEntriesSize() != appendEntries)) {
            throw new IllegalStateException("JRaft native replication settings differ from effective alignment");
        }
        return Map.of("mode", alignment.name(),
                "requestedEffectiveWindow", requestedEffectiveWindow(),
                "nativeConfiguredWindow", configured,
                "sourceDerivedDataWindow", configured + 1,
                "appendBodyThreshold", raft.getMaxBodySize(),
                "appendBodyThresholdScope", "data bytes checked before adding the next entry; not a hard wire-byte limit",
                "snapshotCopyByteLimit", raft.getMaxByteCountPerRpc(),
                "observedDataWindow", "NOT_MEASURED_IN_CASE");
    }

    private Object requestedEffectiveWindow() {
        return alignment == Alignment.EFFECTIVE_V1 ? requests : "UNKNOWN";
    }
}

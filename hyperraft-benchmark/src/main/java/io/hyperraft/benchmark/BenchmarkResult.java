package io.hyperraft.benchmark;

import java.util.List;
import java.util.Map;

public record BenchmarkResult(BenchmarkScenario scenario, int iteration,
                              boolean valid, String invalidReason,
                              long elapsedNanos, long submitted, long succeeded, long failed,
                              long unknownOutcomes, long otherFailures,
                              long backpressured, double submittedTps,
                              double successfulTps, double failedTps,
                              double backpressuredTps,
                              long p50Nanos, long p90Nanos, long p95Nanos,
                              long p99Nanos, long p999Nanos, long maxNanos,
                              long maxScheduleLagNanos,
                              long firstHalfP99Nanos, long secondHalfP99Nanos,
                              long hotP99Nanos, long coldP99Nanos,
                              long commitRate, long applyRate,
                              long elections, long leaderTermChanges,
                              long replicationRequestsPerSecond,
                              long replicationEntriesPerSecond,
                              long failedPeerSends,
                              long peerTransportBackpressureOffers,
                              long peerTransportOutboundRejections,
                              int maxClientInflight, int maxPendingWrites,
                              int maxApplyBacklog, int maxApplyQueueDepth,
                              int maxThreadCount,
                              int firstHalfPendingMax, int secondHalfPendingMax,
                              int firstHalfApplyBacklogMax,
                              int secondHalfApplyBacklogMax,
                              double processCpuPercent, long heapUsedBytes,
                              long gcCount, long youngGcCount, long oldGcCount,
                              long gcPauseMillis, long gcPauseMaxMillis,
                              long allocatedBytes, double allocationBytesPerSecond,
                              Map<String, Integer> leaderDistribution,
                              Map<String, Long> groupSuccesses,
                              List<WindowMetric> windows) {
    public record WindowMetric(int window, long successful,
                               double successfulTps, long p99Nanos,
                               long heapStartBytes, long heapEndBytes,
                               long heapPeakBytes, int maxPendingWrites,
                               int maxApplyBacklog, int maxApplyQueueDepth,
                               long gcCount) { }

    public static BenchmarkResult invalid(BenchmarkScenario scenario, int iteration,
                                          String reason) {
        return new BenchmarkResult(scenario, iteration, false, reason,
                0, 0, 0, 0, 0, 0, 0,
                0, 0, 0, 0,
                0, 0, 0, 0, 0, 0,
                0,
                0, 0,
                0, 0,
                0, 0,
                0, 0,
                0, 0, 0,
                0, 0,
                0, 0, 0, 0, 0, 0, 0, 0, 0,
                -1, 0, 0, 0, 0, 0, -1, -1, -1,
                Map.of(), Map.of(), List.of());
    }
}

package io.hyperraft.benchmark;

/**
 * Native engine observations, with -1 denoting an unavailable numeric metric.
 *
 * <p>Commit/applied totals cover leaders; backlog and pending cover all replicas.
 * Observations are sampled and never mutate consensus state.
 */
public record BenchmarkObservation(long committed, long applied, long elections,
                                   int pending, int backlog, int queueDepth,
                                   String failure) {
}

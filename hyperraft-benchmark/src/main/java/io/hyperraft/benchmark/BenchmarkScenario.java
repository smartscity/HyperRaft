package io.hyperraft.benchmark;

import java.time.Duration;

/**
 * Immutable load settings shared by legacy matrices and independently scheduled cases.
 */
public record BenchmarkScenario(String name, int nodes, int groups, int payloadBytes,
                                int clients, int inflight, Mode mode, long targetTps,
                                int hotPercent, int stripes, Duration warmup,
                                Duration measure, int iterations) {
    public enum Mode { CLOSED, OPEN }

    public BenchmarkScenario {
        if (name == null || !name.matches("[A-Za-z0-9_-]+") || mode == null
                || nodes != 3 && nodes != 5 || groups < 1 || groups > 500 || payloadBytes < 12
                || clients < 1 || inflight < 1 || hotPercent < 0 || hotPercent > 100
                || stripes < 1 || iterations < 1 || warmup.isNegative()
                || measure.isNegative() || measure.isZero()
                || (mode == Mode.OPEN && targetTps < 1)
                || (mode == Mode.CLOSED && targetTps != 0)) {
            throw new IllegalArgumentException("invalid benchmark scenario");
        }
    }
}

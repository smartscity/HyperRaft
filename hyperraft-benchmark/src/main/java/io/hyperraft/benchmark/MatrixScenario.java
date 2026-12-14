package io.hyperraft.benchmark;

/**
 * Validates the complete finite normal-write workload before starting native nodes.
 *
 * <p>Requests are per Group; arrival rate and inflight are aggregate. The receipt
 * history stays below the example's immutable business-state bound.
 */
record MatrixScenario(String name, int groups, int payload, int inflight,
                      int requests, int preload, int arrivalRate, int appendEntries) {
    MatrixScenario {
        if (!name.matches("[a-z0-9-]+") || groups < 1 || groups > 4
                || payload < 29 || payload > 32768
                || inflight < 1 || inflight > FixedAccountDriver.MAX_INFLIGHT
                || requests < 1 || requests > 8192 || preload < 0 || preload > 4096
                || arrivalRate < 0 || arrivalRate > 5000
                || (appendEntries != 1 && appendEntries != 32)) {
            throw new IllegalArgumentException("invalid matrix scenario");
        }
    }
}

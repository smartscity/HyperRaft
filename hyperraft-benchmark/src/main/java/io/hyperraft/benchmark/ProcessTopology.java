package io.hyperraft.benchmark;

import java.util.List;

/**
 * Identifies one of three distinct loopback voters in a fresh benchmark cell.
 */
record ProcessTopology(int local, List<Integer> ports) {
    static final String HOST = "127.0.0.1";

    ProcessTopology {
        ports = List.copyOf(ports);
        if (local < 0 || local >= 3 || ports.size() != 3 || ports.stream().distinct().count() != 3
                || ports.stream().anyMatch(port -> port < 1024 || port > 65535)) {
            throw new IllegalArgumentException("expected three distinct unprivileged loopback ports");
        }
    }
}

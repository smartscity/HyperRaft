package io.hyperraft.observability;

import java.net.InetSocketAddress;
import java.util.Objects;

/**
 * Explicit opt-in for one Server's metric registry and scrape listener.
 *
 * <p>The listener address is required only when enabled. Port zero permits an
 * ephemeral listener in integration tests. A disabled setting allocates no
 * exporter worker or registry meters.
 */
public record ObservationSettings(
        boolean enabled,
        InetSocketAddress listen,
        boolean jvmMetrics) {

    public ObservationSettings {
        if (enabled) {
            Objects.requireNonNull(listen, "listen");
            if (listen.isUnresolved()) {
                throw new IllegalArgumentException("Unresolved metrics listener");
            }
        }
    }

    public static ObservationSettings disabled() {
        return new ObservationSettings(false, null, false);
    }

    public static ObservationSettings enabled(InetSocketAddress listen) {
        return new ObservationSettings(true, listen, true);
    }
}

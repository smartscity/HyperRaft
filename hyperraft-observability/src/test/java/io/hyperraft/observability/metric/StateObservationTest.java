package io.hyperraft.observability.metric;

import org.junit.jupiter.api.Test;

import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Verifies the slow apply boundary independently of wall-clock scheduling.
 */
class StateObservationTest {
    @Test
    void successfulAndFailedAppliesShareTheInclusiveSlowThreshold() {
        try (PrometheusObservationRegistry registry =
                     new PrometheusObservationRegistry("cluster", "node", false)) {
            StateObservation observation = StateObservation.bind(registry);
            observation.completed(TimeUnit.MILLISECONDS.toNanos(49));
            observation.completed(TimeUnit.MILLISECONDS.toNanos(50));
            observation.failed(TimeUnit.MILLISECONDS.toNanos(100));

            assertEquals(2.0, value(registry.scrape(), "hyperraft_state_slow_apply_total"));
        }
    }

    private static double value(String scrape, String name) {
        return scrape.lines()
                .filter(line -> line.startsWith(name + "{"))
                .mapToDouble(line -> Double.parseDouble(line.substring(line.lastIndexOf(' ') + 1)))
                .findFirst().orElseThrow();
    }
}

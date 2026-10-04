package io.hyperraft.observability.metric;

import io.hyperraft.observability.metric.SnapshotObservation.InstallMeasurement;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

class SnapshotObservationTest {
    @Test
    void installCompletionAndCloseRecordOneTerminalOutcome() {
        try (PrometheusObservationRegistry registry =
                     new PrometheusObservationRegistry("c", "n", false)) {
            SnapshotObservation observation = SnapshotObservation.bind(registry);
            InstallMeasurement install = observation.beginInstall();
            install.receivedBytes(64);
            install.completed();
            install.close();
            String scrape = registry.scrape();
            assertTrue(scrape.lines().anyMatch(line ->
                    line.startsWith("hyperraft_snapshot_operations_total{")
                            && line.contains("operation=\"INSTALL\"")
                            && line.contains("result=\"SUCCESS\"")
                            && line.endsWith(" 1.0")), scrape);
            assertTrue(scrape.lines().anyMatch(line ->
                    line.startsWith("hyperraft_snapshot_transfer_bytes_total{")
                            && line.endsWith(" 64.0")), scrape);
            assertTrue(scrape.lines().noneMatch(line ->
                    line.startsWith("hyperraft_snapshot_operations_total{")
                            && line.contains("result=\"FAILURE\"")
                            && line.endsWith(" 1.0")), scrape);
        }
    }

    @Test
    void abandonedInstallRecordsOneFailure() {
        try (PrometheusObservationRegistry registry =
                     new PrometheusObservationRegistry("c", "n", false)) {
            InstallMeasurement install = SnapshotObservation.bind(registry).beginInstall();
            install.close();
            install.close();
            String scrape = registry.scrape();
            assertTrue(scrape.lines().anyMatch(line ->
                    line.startsWith("hyperraft_snapshot_failures_total{")
                            && line.contains("operation=\"INSTALL\"")
                            && line.contains("reason=\"UNAVAILABLE\"")
                            && line.endsWith(" 1.0")), scrape);
        }
    }
}

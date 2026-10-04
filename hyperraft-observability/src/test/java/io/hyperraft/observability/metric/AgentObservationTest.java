package io.hyperraft.observability.metric;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

class AgentObservationTest {
    @Test
    void slowCycleAndFailureUseOneFixedNodeLabel() {
        try (PrometheusObservationRegistry registry =
                     new PrometheusObservationRegistry("c", "n", false)) {
            AgentObservation agent = AgentObservation.bind(registry);
            agent.completedCycle(System.nanoTime() - 60_000_000L);
            agent.failed();
            String scrape = registry.scrape();
            assertTrue(scrape.contains("hyperraft_runtime_agent_cycle_max_seconds{"), scrape);
            assertTrue(scrape.contains("agent=\"replica\""), scrape);
            assertTrue(scrape.lines().anyMatch(line -> line.startsWith(
                    "hyperraft_runtime_agent_cycle_threshold_exceeded_total{")
                    && line.endsWith(" 1.0")), scrape);
            assertTrue(scrape.lines().anyMatch(line -> line.startsWith(
                    "hyperraft_runtime_agent_failures_total{")
                    && line.endsWith(" 1.0")), scrape);
        }
    }
}

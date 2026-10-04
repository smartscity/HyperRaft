package io.hyperraft.observability.diagnostic;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DiagnosticRegistryTest {
    @Test
    void derivesHealthFromPublishedViewsAndRemovesWithdrawnGroups() {
        DiagnosticRegistry registry = new DiagnosticRegistry("cluster", "node");
        assertEquals(HealthStatus.UNKNOWN, registry.snapshot().health());
        registry.register("g", () -> group(true, false, "leader"));
        assertEquals(HealthStatus.HEALTHY, registry.snapshot().health());
        registry.unregister("g");
        assertEquals(HealthStatus.UNKNOWN, registry.snapshot().health());
        registry.register("g", () -> group(true, false, null));
        assertEquals(HealthStatus.DEGRADED, registry.snapshot().health());
        registry.unregister("g");
        registry.register("g", () -> group(false, true, null));
        assertEquals(HealthStatus.UNHEALTHY, registry.snapshot().health());
    }

    @Test
    void failedContributorCannotMakeNodeLookHealthy() {
        DiagnosticRegistry registry = new DiagnosticRegistry("cluster", "node");
        registry.register("g", () -> {
            throw new IllegalStateException("unavailable published view");
        });
        assertEquals(HealthStatus.UNKNOWN, registry.snapshot().health());
        assertTrue(registry.snapshot().groups().isEmpty());
    }

    private static GroupDiagnostic group(boolean running, boolean failed, String leader) {
        return new GroupDiagnostic("g", "FOLLOWER", leader, 1, 1, 1,
                running, failed);
    }
}

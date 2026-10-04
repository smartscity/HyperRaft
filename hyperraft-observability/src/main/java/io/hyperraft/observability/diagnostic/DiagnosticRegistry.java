package io.hyperraft.observability.diagnostic;

import io.hyperraft.observability.catalog.MetricCatalog;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Bounded composite of published Group diagnostic contributors.
 *
 * <p>Registration follows Group hosting lifecycle. Snapshot collection reads
 * each contributor once outside registration locks and tolerates a concurrent
 * Group withdrawal or failed contributor.
 */
public final class DiagnosticRegistry {
    private final String clusterId;
    private final String nodeId;
    private final int maxGroups;
    private final ConcurrentHashMap<String, DiagnosticContributor> contributors =
            new ConcurrentHashMap<>();
    private final HealthPolicy health = new HealthPolicy();

    public DiagnosticRegistry(String clusterId, String nodeId) {
        this.clusterId = Objects.requireNonNull(clusterId, "clusterId");
        this.nodeId = Objects.requireNonNull(nodeId, "nodeId");
        maxGroups = MetricCatalog.load().maxActiveGroups();
    }

    public synchronized void register(String groupId, DiagnosticContributor contributor) {
        Objects.requireNonNull(groupId, "groupId");
        Objects.requireNonNull(contributor, "contributor");
        if (contributors.size() >= maxGroups) {
            throw new IllegalStateException("Diagnostic Group budget exceeded");
        }
        if (contributors.putIfAbsent(groupId, contributor) != null) {
            throw new IllegalStateException("Diagnostic Group already registered: " + groupId);
        }
    }

    public synchronized void unregister(String groupId) {
        contributors.remove(groupId);
    }

    public NodeDiagnosticSnapshot snapshot() {
        List<GroupDiagnostic> groups = new ArrayList<>();
        for (DiagnosticContributor contributor : contributors.values()) {
            try {
                groups.add(contributor.snapshot());
            } catch (RuntimeException ignored) {
                // Health becomes UNKNOWN for a failed read rather than breaking HTTP.
            }
        }
        groups.sort(Comparator.comparing(GroupDiagnostic::groupId));
        HealthStatus status = groups.size() == contributors.size()
                ? health.node(groups) : HealthStatus.UNKNOWN;
        return new NodeDiagnosticSnapshot(clusterId, nodeId, status, groups);
    }
}

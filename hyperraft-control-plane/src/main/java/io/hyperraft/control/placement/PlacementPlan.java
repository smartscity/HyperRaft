package io.hyperraft.control.placement;

import io.hyperraft.core.identity.GroupId;
import java.util.Collections;
import java.util.Comparator;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/**
 * One complete desired-state calculation for a Cluster.
 *
 * <p>Only target locations and diagnostics are present. The caller may later
 * compare this with actual Membership to build a separate migration plan.
 */
public record PlacementPlan(Map<GroupId, GroupPlacementTarget> targets,
                            PlacementDiagnostics diagnostics) {
    public PlacementPlan {
        Objects.requireNonNull(targets, "targets");
        Objects.requireNonNull(diagnostics, "diagnostics");
        Map<GroupId, GroupPlacementTarget> sorted = new TreeMap<>(
                Comparator.comparing(GroupId::value));
        sorted.putAll(targets);
        for (var entry : sorted.entrySet()) {
            if (!entry.getKey().equals(entry.getValue().groupId())) {
                throw new IllegalArgumentException("target Group key mismatch");
            }
        }
        if (sorted.size() != diagnostics.groupCount()) {
            throw new IllegalArgumentException("incomplete placement plan");
        }
        targets = Collections.unmodifiableMap(sorted);
    }
}

package io.hyperraft.control.placement;

import io.hyperraft.core.identity.NodeId;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Owns call-local movement and known failure-domain diagnostics.
 *
 * <p>It observes immutable current and target values only; it never influences
 * candidate selection or changes actual Membership.
 */
final class PlacementDiagnosticsAccumulator {
    private final Map<NodeId, String> domains = new HashMap<>();
    private final boolean domainMetadataAvailable;
    private long added;
    private long removed;
    private long roleChanges;
    private int degradedVoterDomains;
    private int degradedReplicaDomains;

    PlacementDiagnosticsAccumulator(Iterable<PlacementNode> nodes, PlacementTopology topology) {
        boolean known = false;
        for (PlacementNode node : nodes) {
            String domain = topology.failureDomain(node);
            domains.put(node.nodeId(), domain);
            known |= domain != null;
        }
        domainMetadataAvailable = known;
    }

    void record(CurrentGroupPlacement current, GroupPlacementTarget target) {
        Set<NodeId> before = current.nodes();
        Set<NodeId> after = target.nodes();
        added += after.stream().filter(node -> !before.contains(node)).count();
        removed += before.stream().filter(node -> !after.contains(node)).count();
        roleChanges += after.stream().filter(before::contains)
                .filter(node -> current.voters().contains(node)
                        != target.voters().contains(node)).count();
        if (!domainMetadataAvailable) {
            return;
        }
        long voterDomains = target.voters().stream().map(domains::get)
                .filter(Objects::nonNull).distinct().count();
        long replicaDomains = after.stream().map(domains::get)
                .filter(Objects::nonNull).distinct().count();
        if (voterDomains < 3) {
            degradedVoterDomains++;
        }
        if (replicaDomains < 5) {
            degradedReplicaDomains++;
        }
    }

    PlacementMovement movement() {
        return new PlacementMovement(added, removed, roleChanges);
    }

    boolean domainMetadataAvailable() {
        return domainMetadataAvailable;
    }

    int degradedVoterDomains() {
        return degradedVoterDomains;
    }

    int degradedReplicaDomains() {
        return degradedReplicaDomains;
    }
}

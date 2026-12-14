package io.hyperraft.control.rebalance.plan;

import io.hyperraft.control.cluster.ControlInventory;
import io.hyperraft.core.governance.CanonicalGovernanceEncoding;
import io.hyperraft.core.identity.NodeId;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Fingerprints the immutable configured topology and current local placement restrictions.
 *
 * <p>This is a content identity, not an invented Discovery revision. S2 does
 * not permit live unversioned inventory mutation or legacy Drain admission;
 * a changed deployment inventory requires a new preview.
 */
final class RebalanceInventoryFacts {
    private RebalanceInventoryFacts() {}

    /**
     * Binds topology and protected Groups through the existing signed-off plan
     * field. Unconfigured deployments preserve the original policy identity.
     */
    static String policyVersion(ControlInventory inventory) {
        return inventory.topology().fingerprint()
                .map(digest -> "3v2l-three-zone-v1-" + digest)
                .orElse(RebalancePlanBuilder.POLICY_VERSION);
    }

    static Map<NodeId, String> nodes(ControlInventory inventory) {
        return inventory.nodes().stream().collect(Collectors.toUnmodifiableMap(node -> node,
                node -> CanonicalGovernanceEncoding.digest("hyperraft-rebalance-node-v1",
                        List.of(node.value(), inventory.registry().nodes().get(node).endpoint().host(),
                                Integer.toString(inventory.registry().nodes().get(node).endpoint().port()),
                                inventory.registry().transportProviders().get(node),
                                inventory.intents().state(node).name()))));
    }

    static String digest(ControlInventory inventory) {
        var versions = nodes(inventory);
        return CanonicalGovernanceEncoding.digest("hyperraft-rebalance-inventory-v1", Map.of(
                "clusterId", inventory.clusterId().value(),
                "complete", inventory.completeGroupInventory(),
                "groups", inventory.groups().stream().map(group -> group.value()).sorted().toList(),
                "nodes", versions.entrySet().stream().sorted(Map.Entry.comparingByKey(
                        java.util.Comparator.comparing(NodeId::value)))
                        .map(entry -> List.of(entry.getKey().value(), entry.getValue())).toList()));
    }
}

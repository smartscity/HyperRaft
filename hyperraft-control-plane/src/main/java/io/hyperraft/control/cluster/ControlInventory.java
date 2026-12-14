package io.hyperraft.control.cluster;

import io.hyperraft.control.group.GroupAdministration;
import io.hyperraft.control.node.NodeIntentStore;
import io.hyperraft.control.operation.ControlFailure;
import io.hyperraft.control.placement.CurrentGroupPlacement;
import io.hyperraft.control.placement.GroupPlacementRequest;
import io.hyperraft.control.placement.NodeLoad;
import io.hyperraft.control.placement.NodePlacementState;
import io.hyperraft.control.placement.PlacementInput;
import io.hyperraft.control.placement.PlacementNode;
import io.hyperraft.control.placement.PlacementPolicy;
import io.hyperraft.control.placement.PlacementTopology;
import io.hyperraft.control.rebalance.RebalanceObservation;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.membership.model.StableMembership;
import io.hyperraft.discovery.Registry;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * One configured Cluster/Group inventory and its actual-state observations.
 *
 * <p>The configured Group set bounds scans. Every Placement calculation reads
 * fresh effective Membership; a missing or Joint observation blocks a complete
 * preview instead of fabricating desired state.
 */
public final class ControlInventory {
    private final ClusterId clusterId;
    private final Registry registry;
    private final List<GroupId> groups;
    private final GroupAdministration administration;
    private final NodeIntentStore intents;
    private final boolean completeGroupInventory;
    private final PlacementTopology topology;

    public ControlInventory(ClusterId clusterId, Registry registry,
                            Set<GroupId> groups, GroupAdministration administration,
                            NodeIntentStore intents) {
        this(clusterId, registry, groups, administration, intents, false);
    }

    public ControlInventory(ClusterId clusterId, Registry registry,
                            Set<GroupId> groups, GroupAdministration administration,
                            NodeIntentStore intents, boolean completeGroupInventory) {
        this(clusterId, registry, groups, administration, intents, completeGroupInventory, PlacementTopology.NONE);
    }

    /**
     * Pins placement and governed migration to the same startup inventory.
     */
    public ControlInventory(ClusterId clusterId, Registry registry,
                            Set<GroupId> groups, GroupAdministration administration,
                            NodeIntentStore intents, boolean completeGroupInventory, PlacementTopology topology) {
        this.clusterId = Objects.requireNonNull(clusterId, "clusterId");
        this.registry = Objects.requireNonNull(registry, "registry");
        Objects.requireNonNull(groups, "groups");
        this.administration = Objects.requireNonNull(administration, "administration");
        this.intents = Objects.requireNonNull(intents, "intents");
        this.completeGroupInventory = completeGroupInventory;
        if (!registry.clusterNodes().containsKey(clusterId) || groups.isEmpty()
                || groups.size() > 10_000) {
            throw new IllegalArgumentException("invalid Control inventory");
        }
        this.groups = groups.stream().sorted(Comparator.comparing(GroupId::value)).toList();
        this.topology = Objects.requireNonNull(topology, "topology");
        topology.validateInventory(nodes(), groups, completeGroupInventory);
    }

    public PlacementTopology topology() {
        return topology;
    }

    public ClusterId clusterId() {
        return clusterId;
    }

    public List<GroupId> groups() {
        return groups;
    }

    public Set<NodeId> nodes() {
        return registry.clusterNodes().get(clusterId);
    }

    public Registry registry() {
        return registry;
    }

    public NodeIntentStore intents() {
        return intents;
    }

    public boolean contains(GroupId groupId) {
        return groups.contains(groupId);
    }

    /**
     * Whether the deployer attests that every Group in this Cluster is listed.
     *
     * <p>The current Discovery Registry contains Node topology but no Group
     * catalog, so Control cannot independently prove this assertion.
     */
    public boolean completeGroupInventory() {
        return completeGroupInventory;
    }

    /**
     * Reads actual Group state for an already authorized aggregate view.
     */
    public RebalanceObservation observe(GroupId groupId) {
        if (!contains(groupId)) {
            throw new ControlFailure(ControlFailure.Code.NOT_FOUND);
        }
        return administration.observe(groupId);
    }

    /**
     * Builds a complete Planner input from actual stable Membership.
     *
     * <p>The caller runs this bounded but potentially slow scan off the HTTP
     * request worker. No Replica or Membership state is mutated.
     */
    public PlacementInput placementInput() {
        return placementInput(null);
    }

    /**
     * Previews a drain before publishing intent by excluding one Node locally.
     */
    public PlacementInput placementInputExcluding(NodeId excluded) {
        Objects.requireNonNull(excluded, "excluded");
        if (!nodes().contains(excluded)) {
            throw new ControlFailure(ControlFailure.Code.NOT_FOUND);
        }
        return placementInput(excluded);
    }

    private PlacementInput placementInput(NodeId excluded) {
        Map<NodeId, NodeLoad> loads = new HashMap<>();
        nodes().forEach(node -> loads.put(node, new NodeLoad(0, 0)));
        List<GroupPlacementRequest> requests = new ArrayList<>(groups.size());
        for (GroupId groupId : groups) {
            RebalanceObservation observed = administration.observe(groupId);
            if (!(observed.membership().configuration()
                    instanceof StableMembership stable)) {
                throw new ControlFailure(ControlFailure.Code.OPERATION_CONFLICT);
            }
            Set<NodeId> voters = stable.members().voters();
            Set<NodeId> learners = stable.members().learners();
            if (!nodes().containsAll(voters) || !nodes().containsAll(learners)) {
                throw new ControlFailure(ControlFailure.Code.TARGET_UNAVAILABLE);
            }
            voters.forEach(node -> loads.computeIfPresent(node, (id, load) -> load.withVoter()));
            learners.forEach(node -> loads.computeIfPresent(node, (id, load) -> load.withLearner()));
            requests.add(new GroupPlacementRequest(groupId,
                    new CurrentGroupPlacement(groupId, voters, learners),
                    io.hyperraft.control.placement.PlacementConstraints.NONE));
        }
        List<PlacementNode> candidates = nodes().stream()
                .sorted(Comparator.comparing(NodeId::value))
                .map(node -> new PlacementNode(clusterId, node,
                        node.equals(excluded) ? NodePlacementState.DRAINING
                                : intents.state(node),
                        loads.get(node), null))
                .toList();
        return new PlacementInput(clusterId, candidates, requests,
                PlacementPolicy.DEFAULT, topology);
    }
}

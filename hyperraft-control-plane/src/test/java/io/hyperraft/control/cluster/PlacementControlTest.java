package io.hyperraft.control.cluster;

import io.hyperraft.control.group.GroupAdministration;
import io.hyperraft.control.group.SnapshotView;
import io.hyperraft.control.node.NodeIntentStore;
import io.hyperraft.control.placement.NodePlacementState;
import io.hyperraft.control.rebalance.RebalanceObservation;
import io.hyperraft.control.rebalance.ReplicaObservation;
import io.hyperraft.control.security.AuthorizationPolicy;
import io.hyperraft.control.security.ControlPrincipal;
import io.hyperraft.control.security.ControlResource;
import io.hyperraft.control.security.Role;
import io.hyperraft.control.security.RoleAssignment;
import io.hyperraft.core.cluster.Node;
import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.membership.model.GroupMembership;
import io.hyperraft.core.membership.model.GroupMembershipConfig;
import io.hyperraft.discovery.Registry;
import io.hyperraft.transport.rpc.AdminCommand;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class PlacementControlTest {
    @Test
    void previewUsesActualMembershipAndExcludesDrainingNodeWithoutMutation() {
        ClusterId cluster = new ClusterId("cluster");
        GroupId group = new GroupId("group");
        Map<NodeId, Node> nodes = new HashMap<>();
        Map<NodeId, String> providers = new HashMap<>();
        for (int index = 1; index <= 6; index++) {
            NodeId id = new NodeId("n" + index);
            nodes.put(id, new Node(id, new Endpoint("127.0.0.1", 20_000 + index)));
            providers.put(id, "aeron");
        }
        Registry registry = new Registry(Map.of(cluster, nodes.keySet()),
                nodes, providers);
        NodeId draining = new NodeId("n5");
        NodeIntentStore intents = new NodeIntentStore() {
            @Override
            public NodePlacementState state(NodeId nodeId) {
                return draining.equals(nodeId) ? NodePlacementState.DRAINING
                        : NodePlacementState.ACTIVE;
            }

            @Override
            public void markDraining(NodeId nodeId) {
                throw new AssertionError("preview cannot mutate intent");
            }

            @Override
            public void clearDraining(NodeId nodeId) {
                throw new AssertionError("preview cannot mutate intent");
            }

            @Override
            public Set<NodeId> drainingNodes() {
                return Set.of(draining);
            }
        };
        AtomicInteger mutations = new AtomicInteger();
        GroupAdministration administration = new GroupAdministration() {
            @Override
            public RebalanceObservation observe(GroupId requested) {
                GroupMembership membership = GroupMembership.bootstrap(
                        new GroupMembershipConfig(Set.of(new NodeId("n1"),
                                new NodeId("n2"), new NodeId("n3")),
                                Set.of(new NodeId("n4"), draining)));
                Map<NodeId, ReplicaObservation> replicas = new HashMap<>();
                nodes.keySet().forEach(node -> replicas.put(node,
                        new ReplicaObservation(node, true,
                                membership.configuration().participants().contains(node),
                                5, false)));
                return new RebalanceObservation(requested, membership,
                        new NodeId("n1"), 5, false, replicas);
            }

            @Override
            public void changeMembership(GroupId groupId,
                                         AdminCommand.ChangeMembership change) {
                mutations.incrementAndGet();
            }

            @Override
            public void transferLeadership(GroupId groupId, NodeId target) {
                mutations.incrementAndGet();
            }

            @Override
            public SnapshotView snapshot(GroupId groupId) {
                mutations.incrementAndGet();
                return new SnapshotView(false, 0, 0, 0);
            }

            @Override
            public SnapshotView captureSnapshot(GroupId groupId) {
                mutations.incrementAndGet();
                return new SnapshotView(false, 0, 0, 0);
            }
        };
        ControlInventory inventory = new ControlInventory(cluster, registry,
                Set.of(group), administration, intents);
        ControlPrincipal viewer = new ControlPrincipal("viewer", Set.of(
                new RoleAssignment(Role.VIEWER, new ControlResource.Cluster(cluster))));
        var plan = new PlacementControl(inventory, new AuthorizationPolicy())
                .preview(viewer);

        assertEquals(Set.of(group), plan.targets().keySet());
        assertFalse(plan.targets().get(group).nodes().contains(draining));
        assertEquals(0, mutations.get());
    }
}

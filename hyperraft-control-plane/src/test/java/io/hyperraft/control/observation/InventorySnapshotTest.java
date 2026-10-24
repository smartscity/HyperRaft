package io.hyperraft.control.observation;

import io.hyperraft.control.cluster.ControlInventory;
import io.hyperraft.control.group.GroupAdministration;
import io.hyperraft.control.group.SnapshotView;
import io.hyperraft.control.node.NodeIntentStore;
import io.hyperraft.control.placement.NodePlacementState;
import io.hyperraft.control.rebalance.RebalanceObservation;
import io.hyperraft.core.cluster.Node;
import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.membership.model.GroupMembership;
import io.hyperraft.core.membership.model.GroupMembershipConfig;
import io.hyperraft.core.membership.model.StableMembership;
import io.hyperraft.discovery.Registry;
import io.hyperraft.transport.rpc.AdminCommand;
import io.hyperraft.transport.rpc.AdminNodeView;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class InventorySnapshotTest {
    private static final Instant NOW = Instant.parse("2026-10-17T00:00:00Z");
    private static final NodeId NODE = new NodeId("node");
    private static final GroupId A = new GroupId("a");
    private static final GroupId B = new GroupId("b");

    @Test
    void filtersAndSortsBeforePagingAndNeverTreatsUnknownAsZero() {
        InventorySnapshot snapshot = new InventorySnapshot(inventory(),
                Map.of(A, reading(A, 7)), NOW, false);
        var page = InventoryQuery.parse(Map.of("sortField", "term", "sortOrder", "desc", "limit", "1"), false)
                .groups(snapshot);
        assertEquals(2, page.get("total"));
        assertEquals("a", ((InventorySnapshot.GroupRow) ((List<?>) page.get("items")).getFirst()).groupId());
        assertNull(snapshot.summary().get("voterCount"));
        assertEquals(1L, snapshot.summary().get("unknownGroups"));
        assertEquals(1, InventoryQuery.parse(Map.of("health", "UNKNOWN"), false).groups(snapshot).get("total"));
        assertNull(snapshot.nodes().getFirst().voterCount());
        assertThrows(IllegalArgumentException.class,
                () -> InventoryQuery.parse(Map.of("sortField", "unknown"), false));
        assertThrows(IllegalArgumentException.class,
                () -> InventoryQuery.parse(Map.of("limit", "101"), false));
    }

    @Test
    void completeFreshCountsExpireAndDoNotClaimCompleteClusterInventory() {
        var samples = Map.of(A, reading(A, 7), B, reading(B, 9));
        InventorySnapshot snapshot = new InventorySnapshot(inventory(), samples, NOW, false);
        assertEquals(2L, snapshot.summary().get("voterCount"));
        assertEquals(2L, snapshot.summary().get("leaderCount"));
        assertEquals(false, snapshot.summary().get("completeGroupInventory"));
        assertEquals(2L, snapshot.nodes().getFirst().groupCount());
        InventorySnapshot expired = new InventorySnapshot(inventory(), samples, NOW.plusSeconds(31), false);
        assertNull(expired.summary().get("voterCount"));
        assertEquals(ObservationHealth.UNKNOWN, expired.groups().getFirst().health());
        assertEquals(7L, expired.groups().getFirst().term());
        assertTrue(expired.groups().getFirst().stale());
    }

    @Test
    void missingNodeOrUncommittedMembershipCannotProduceHealthyExactCounts() {
        NodeId absent = new NodeId("absent");
        var view = view(3, 4);
        var partial = ObservedGroup.from(A, NOW, Set.of(NODE, absent), Map.of(NODE, view));
        assertEquals(ObservationHealth.UNKNOWN, partial.health());
        assertFalse(partial.complete());
        var pending = ObservedGroup.from(A, NOW, Set.of(NODE), Map.of(NODE, view));
        assertFalse(pending.membershipCommitted());
        assertEquals(ObservationHealth.DEGRADED, pending.health());
    }

    @Test
    void conflictingLeadersAndHigherTermsDoNotPublishAnAuthoritativeLeader() {
        NodeId other = new NodeId("other");
        var follower = new AdminNodeView(other, true, true, view(1, 0).membership(),
                false, NODE, 8, 0, 0, false, Map.of());
        var obsolete = ObservedGroup.from(A, NOW, Set.of(NODE, other),
                Map.of(NODE, view(7, 0), other, follower));
        assertNull(obsolete.leader());
        assertEquals(ObservationHealth.DEGRADED, obsolete.health());
        var rival = new AdminNodeView(other, true, true, view(1, 0).membership(),
                true, other, 7, 0, 0, false, Map.of());
        var conflict = ObservedGroup.from(A, NOW, Set.of(NODE, other),
                Map.of(NODE, view(7, 0), other, rival));
        assertNull(conflict.leader());
        assertNull(conflict.membershipKind());
        var snapshot = new InventorySnapshot(inventory(), Map.of(A, conflict, B, reading(B, 1)), NOW, false);
        assertEquals(1L, snapshot.summary().get("unhealthyGroups"));
        assertNull(snapshot.summary().get("leaderCount"));
    }

    @Test
    void refreshIsCoalescedAndCloseStopsAdmission() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger calls = new AtomicInteger();
        ControlReadModel model = new ControlReadModel(inventory(), group -> {
            calls.incrementAndGet();
            entered.countDown();
            assertTrue(release.await(5, TimeUnit.SECONDS));
            return reading(group, 1);
        }, Clock.fixed(NOW, ZoneOffset.UTC));
        try {
            model.snapshot();
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            for (int i = 0; i < 100; i++) {
                assertNull(model.snapshot().summary().get("voterCount"));
            }
            assertEquals(1, calls.get());
        } finally {
            release.countDown();
            model.close();
        }
        assertThrows(io.hyperraft.control.operation.ControlFailure.class, model::snapshot);
    }

    static ObservedGroup reading(GroupId group, long term) {
        return ObservedGroup.from(group, NOW, Set.of(NODE), Map.of(NODE, view(term, 0)));
    }

    private static AdminNodeView view(long term, long membershipIndex) {
        return new AdminNodeView(NODE, true, true,
                new GroupMembership(new StableMembership(new GroupMembershipConfig(Set.of(NODE), Set.of())), membershipIndex),
                true, NODE, term, 0, 0, false, Map.of());
    }

    static ControlInventory inventory() {
        ClusterId cluster = new ClusterId("cluster");
        Registry registry = new Registry(Map.of(cluster, Set.of(NODE)),
                Map.of(NODE, new Node(NODE, new Endpoint("127.0.0.1", 20001))), Map.of(NODE, "aeron"));
        GroupAdministration unused = new GroupAdministration() {
            public RebalanceObservation observe(GroupId group) { throw new AssertionError(); }
            public void changeMembership(GroupId group, AdminCommand.ChangeMembership change) { throw new AssertionError(); }
            public void transferLeadership(GroupId group, NodeId node) { throw new AssertionError(); }
            public SnapshotView snapshot(GroupId group) { throw new AssertionError(); }
            public SnapshotView captureSnapshot(GroupId group) { throw new AssertionError(); }
        };
        NodeIntentStore intents = new NodeIntentStore() {
            public NodePlacementState state(NodeId node) { return NodePlacementState.ACTIVE; }
            public void markDraining(NodeId node) { throw new AssertionError(); }
            public void clearDraining(NodeId node) { throw new AssertionError(); }
            public Set<NodeId> drainingNodes() { return Set.of(); }
        };
        return new ControlInventory(cluster, registry, Set.of(A, B), unused, intents);
    }
}

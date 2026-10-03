package io.hyperraft.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.membership.model.GroupMembershipConfig;
import io.hyperraft.runtime.config.ElectionConfig;
import io.hyperraft.transport.codec.DefaultCommandCodec;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Exercises new local Group creation, Snapshot catch-up, and catalog recovery.
 */
final class DynamicReplicaLifecycleAcceptanceTest {
    private static final GroupId GROUP = new GroupId("dynamic-primary");
    private static final GroupId OTHER = new GroupId("dynamic-other");
    private static final ElectionConfig ELECTION = new ElectionConfig(
            Duration.ofMillis(300), Duration.ofMillis(600), Duration.ofMillis(70));

    @TempDir Path temporary;

    @Test
    void absentTargetStartsAsLearnerInstallsSnapshotAndRecoversOnRestart() throws Exception {
        Map<NodeId, Map<GroupId, CounterStateMachine>> machines = new ConcurrentHashMap<>();
        try (ClusterHarness cluster = ClusterHarness.typedWithLearnersAndHosting(
                temporary, 4, 3, ELECTION, List.of(GROUP, OTHER),
                (node, group) -> {
                    CounterStateMachine machine = new CounterStateMachine();
                    machines.computeIfAbsent(node, ignored -> new ConcurrentHashMap<>())
                            .put(group, machine);
                    return machine;
                }, (node, group) -> !node.equals(new NodeId("node-4"))
                        || group.equals(OTHER))) {
            cluster.startAll();
            cluster.await(() -> cluster.leaderIndex(GROUP) >= 0, Duration.ofSeconds(20));
            int leader = cluster.leaderIndex(GROUP);
            NodeId target = cluster.id(3);
            assertFalse(cluster.server(3).replicas().containsKey(GROUP));
            byte[] command = new DefaultCommandCodec().encode(new CounterStateMachine.Add(5));
            var entry = cluster.server(leader).append(GROUP, command).get(10, TimeUnit.SECONDS);
            cluster.await(() -> cluster.server(leader).applyView(GROUP).appliedIndex()
                    >= entry.index(), Duration.ofSeconds(20));
            cluster.server(leader).captureSnapshot(GROUP).get(10, TimeUnit.SECONDS);

            GroupMembershipConfig seed = new GroupMembershipConfig(
                    Set.of(cluster.id(0), cluster.id(1), cluster.id(2)), Set.of(target));
            var hosted = cluster.server(3).ensureReplica(GROUP, seed);
            assertSame(hosted, cluster.server(3).ensureReplica(GROUP, seed));
            assertFalse(cluster.server(3).queryMembership(GROUP).isVoter(target));
            cluster.server(leader).addLearner(GROUP, target).get(20, TimeUnit.SECONDS);
            cluster.await(() -> machines.get(target).get(GROUP).observedValue() == 5,
                    Duration.ofSeconds(20));
            cluster.await(() -> cluster.server(3).queryMembership(GROUP)
                    .configuration().learners().contains(target), Duration.ofSeconds(20));

            cluster.stop(3);
            cluster.start(3);
            cluster.await(() -> machines.get(target).get(GROUP).observedValue() == 5,
                    Duration.ofSeconds(20));
            assertEquals(5, machines.get(target).get(GROUP).observedValue());
            assertTrue(cluster.server(3).replicas().containsKey(GROUP));
            assertFalse(cluster.server(3).queryMembership(GROUP).isVoter(target));

            int currentLeader = cluster.leaderIndex(GROUP);
            int source = java.util.stream.IntStream.range(0, 3)
                    .filter(index -> index != currentLeader).findFirst().orElseThrow();
            cluster.server(currentLeader).replaceVoter(GROUP, cluster.id(source), target, false)
                    .get(20, TimeUnit.SECONDS);
            var removal = cluster.server(currentLeader)
                    .confirmRemoval(GROUP, cluster.id(source), Duration.ofSeconds(10))
                    .get(15, TimeUnit.SECONDS);
            cluster.server(source).destroyReplica(GROUP, removal);
            assertFalse(cluster.server(source).replicas().containsKey(GROUP));
            cluster.stop(source);
            cluster.start(source);
            assertFalse(cluster.server(source).replicas().containsKey(GROUP));
        }
    }
}

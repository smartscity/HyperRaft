package io.hyperraft.control.rebalance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.hyperraft.control.placement.GroupPlacementTarget;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.membership.model.GroupMembership;
import io.hyperraft.core.membership.model.GroupMembershipConfig;
import io.hyperraft.core.membership.model.StableMembership;
import java.time.Duration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/**
 * Exercises bounded orchestration through a stateful administration port.
 */
final class RebalanceExecutorTest {
    private static final GroupId GROUP = new GroupId("rebalance-executor");
    private static final NodeId A = new NodeId("a");
    private static final NodeId B = new NodeId("b");
    private static final NodeId C = new NodeId("c");
    private static final NodeId D = new NodeId("d");
    private static final NodeId E = new NodeId("e");
    private static final NodeId F = new NodeId("f");

    @Test
    void learnerMigrationConvergesAfterCatchUpWithoutPrematureRemoval() throws Exception {
        FakeAdministration administration = new FakeAdministration(
                Set.of(A, B, C), Set.of(D, E), Set.of(A, B, C, D, E));
        administration.deferCatchUp = true;
        GroupPlacementTarget target = target(Set.of(A, B, C), Set.of(E, F));
        try (RebalanceExecutor executor = new RebalanceExecutor(administration, policy())) {
            var result = executor.submit(target);
            await(() -> administration.hasLearner(F));
            assertFalse(result.isDone());
            assertTrue(administration.hasLearner(D));
            administration.catchUp(F);
            var actual = result.get(5, TimeUnit.SECONDS);
            assertEquals(target.voters(), actual.membership().configuration().voters());
            assertEquals(target.learners(), actual.membership().configuration().learners());
            assertEquals(target.nodes(), actual.hostedNodes());
            assertTrue(administration.events.indexOf("add:f")
                    < administration.events.indexOf("remove:d"));
            assertEquals(RebalanceStatus.Phase.COMPLETED,
                    executor.statuses().get(GROUP).phase());
        }
    }

    @Test
    void responseLossAfterVoterReplacementReobservesActualMembership() throws Exception {
        FakeAdministration administration = new FakeAdministration(
                Set.of(A, B, C), Set.of(D, E), Set.of(A, B, C, D, E, F));
        administration.responseLostAfterReplacement = true;
        GroupPlacementTarget target = target(Set.of(A, B, F), Set.of(D, E));
        try (RebalanceExecutor executor = new RebalanceExecutor(administration, policy())) {
            var actual = executor.submit(target).get(5, TimeUnit.SECONDS);
            assertEquals(target.voters(), actual.membership().configuration().voters());
            assertEquals(target.nodes(), actual.hostedNodes());
            assertEquals(1, administration.replacements);
        }
    }

    @Test
    void completelyNewVoterSetReplacesOneAtATimeAndTransfersLeaderLast()
            throws Exception {
        FakeAdministration administration = new FakeAdministration(
                Set.of(A, B, C), Set.of(D, E), Set.of(A, B, C, D, E));
        GroupPlacementTarget target = target(Set.of(D, E, F), Set.of(A, B));
        try (RebalanceExecutor executor = new RebalanceExecutor(administration, policy())) {
            RebalanceObservation actual = executor.submit(target).get(5, TimeUnit.SECONDS);
            assertEquals(target.voters(), actual.membership().configuration().voters());
            assertEquals(target.learners(), actual.membership().configuration().learners());
            assertEquals(target.nodes(), actual.hostedNodes());
            assertEquals(3, administration.replacements);
            assertTrue(administration.events.indexOf("transfer:d")
                    < administration.events.lastIndexOf("replace:a:f"));
        }
    }

    @Test
    void roleSwapUsesJointReplacementAndKeepsFormerVoterAsLearner() throws Exception {
        FakeAdministration administration = new FakeAdministration(
                Set.of(A, B, C), Set.of(D, E), Set.of(A, B, C, D, E));
        GroupPlacementTarget wanted = target(Set.of(A, B, D), Set.of(C, E));
        try (RebalanceExecutor executor = new RebalanceExecutor(administration, policy())) {
            RebalanceObservation result = executor.submit(wanted).get(5, TimeUnit.SECONDS);
            assertEquals(wanted.voters(), result.membership().configuration().voters());
            assertEquals(wanted.learners(), result.membership().configuration().learners());
            assertEquals(wanted.nodes(), result.hostedNodes());
            assertEquals(1, administration.replacements);
            assertFalse(administration.events.stream().anyMatch(event ->
                    event.startsWith("destroy:") || event.startsWith("ensure:")));
        }
    }

    @Test
    void targetFailureDuringCatchUpBlocksWithoutRemovingSourceThenResumes()
            throws Exception {
        FakeAdministration administration = new FakeAdministration(
                Set.of(A, B, C), Set.of(D, E), Set.of(A, B, C, D, E));
        administration.deferCatchUp = true;
        GroupPlacementTarget target = target(Set.of(A, B, F), Set.of(D, E));
        try (RebalanceExecutor executor = new RebalanceExecutor(administration, policy())) {
            CompletableFuture<RebalanceObservation> first = executor.submit(target);
            await(() -> administration.hasLearner(F));
            administration.unavailable.add(F);
            assertEquals(RebalanceFailure.Reason.TARGET_UNAVAILABLE, reason(first));
            assertEquals(Set.of(A, B, C), administration.voters());
            assertEquals(0, administration.replacements);

            administration.unavailable.remove(F);
            administration.catchUp(F);
            RebalanceObservation resumed = executor.submit(target).get(5, TimeUnit.SECONDS);
            assertEquals(target.voters(), resumed.membership().configuration().voters());
            assertEquals(1, administration.replacements);
        }
    }

    @Test
    void leaderChangeDuringCatchUpUsesNewActualLeader() throws Exception {
        FakeAdministration administration = new FakeAdministration(
                Set.of(A, B, C), Set.of(D, E), Set.of(A, B, C, D, E));
        administration.deferCatchUp = true;
        GroupPlacementTarget target = target(Set.of(A, B, F), Set.of(D, E));
        try (RebalanceExecutor executor = new RebalanceExecutor(administration, policy())) {
            var result = executor.submit(target);
            await(() -> administration.hasLearner(F));
            administration.leader = B;
            administration.catchUp(F);
            assertEquals(target.voters(), result.get(5, TimeUnit.SECONDS)
                    .membership().configuration().voters());
        }
    }

    @Test
    void executorRestartDuringCatchUpReobservesMembershipAndResumes() throws Exception {
        FakeAdministration administration = new FakeAdministration(
                Set.of(A, B, C), Set.of(D, E), Set.of(A, B, C, D, E));
        administration.deferCatchUp = true;
        GroupPlacementTarget wanted = target(Set.of(A, B, F), Set.of(D, E));
        RebalanceExecutor first = new RebalanceExecutor(administration, policy());
        var accepted = first.submit(wanted);
        await(() -> administration.hasLearner(F));
        first.close();
        assertEquals(RebalanceFailure.Reason.SERVER_STOPPED, reason(accepted));
        assertEquals(Set.of(A, B, C), administration.voters());

        administration.catchUp(F);
        try (RebalanceExecutor resumed = new RebalanceExecutor(administration, policy())) {
            assertEquals(wanted.voters(), resumed.submit(wanted).get(5, TimeUnit.SECONDS)
                    .membership().configuration().voters());
            assertEquals(1, administration.replacements);
        }
    }

    @Test
    void repeatedObservationTimeoutEndsWithExplicitTerminalStatus() {
        FakeAdministration administration = new FakeAdministration(
                Set.of(A, B, C), Set.of(D, E), Set.of(A, B, C, D, E));
        administration.observationTimeout = true;
        try (RebalanceExecutor executor = new RebalanceExecutor(administration, policy())) {
            assertEquals(RebalanceFailure.Reason.TIMEOUT,
                    reason(executor.submit(target(Set.of(A, B, F), Set.of(D, E)))));
        }
    }

    @Test
    void manyGroupsCannotExceedSharedWorkerAndAdmissionBounds() {
        FakeAdministration administration = new FakeAdministration(
                Set.of(A, B, C), Set.of(D, E), Set.of(A, B, C, D, E));
        administration.leader = null;
        RebalanceExecutionPolicy limits = new RebalanceExecutionPolicy(2, 2,
                Duration.ofMillis(10), Duration.ofSeconds(1),
                Duration.ofSeconds(1), Duration.ofSeconds(1), Duration.ofSeconds(1));
        try (RebalanceExecutor executor = new RebalanceExecutor(administration, limits)) {
            var first = executor.submit(new GroupPlacementTarget(new GroupId("bounded-1"),
                    Set.of(A, B, F), Set.of(D, E)));
            var second = executor.submit(new GroupPlacementTarget(new GroupId("bounded-2"),
                    Set.of(A, B, F), Set.of(D, E)));
            for (int index = 3; index <= 100; index++) {
                var rejected = executor.submit(new GroupPlacementTarget(
                        new GroupId("bounded-" + index), Set.of(A, B, F), Set.of(D, E)));
                assertEquals(RebalanceFailure.Reason.BACKPRESSURE, reason(rejected));
            }
            assertEquals(2, executor.statuses().size());
            assertFalse(first.isDone());
            assertFalse(second.isDone());
        }
    }

    @Test
    void concurrentMembershipChangeWaitsThenReconcilesFreshState() throws Exception {
        FakeAdministration administration = new FakeAdministration(
                Set.of(A, B, C), Set.of(D, E), Set.of(A, B, C, D, E));
        administration.membershipBusy = true;
        GroupPlacementTarget wanted = target(Set.of(A, B, F), Set.of(D, E));
        try (RebalanceExecutor executor = new RebalanceExecutor(administration, policy())) {
            var accepted = executor.submit(wanted);
            await(() -> executor.statuses().get(GROUP).action()
                    instanceof RebalanceAction.Wait wait
                    && wait.reason() == RebalanceAction.Wait.Reason.MEMBERSHIP_CHANGE);
            assertEquals(0, administration.replacements);
            administration.membershipBusy = false;
            assertEquals(wanted.voters(), accepted.get(5, TimeUnit.SECONDS)
                    .membership().configuration().voters());
        }
    }

    @Test
    void sameTargetAttachesWhileDifferentTargetAndSharedNodePressureReject() {
        FakeAdministration administration = new FakeAdministration(
                Set.of(A, B, C), Set.of(D, E), Set.of(A, B, C, D, E));
        administration.leader = null;
        var wanted = target(Set.of(A, B, F), Set.of(D, E));
        var changed = target(Set.of(A, C, F), Set.of(D, E));
        try (RebalanceExecutor executor = new RebalanceExecutor(administration,
                new RebalanceExecutionPolicy(2, 1, Duration.ofMillis(10),
                        Duration.ofSeconds(1), Duration.ofSeconds(1),
                        Duration.ofSeconds(1), Duration.ofSeconds(1)))) {
            var first = executor.submit(wanted);
            assertSame(first, executor.submit(wanted));
            assertEquals(RebalanceFailure.Reason.TARGET_CHANGED,
                    reason(executor.submit(changed)));
            var other = new GroupPlacementTarget(new GroupId("other"),
                    Set.of(A, B, F), Set.of(D, E));
            assertEquals(RebalanceFailure.Reason.BACKPRESSURE,
                    reason(executor.submit(other)));
        }
    }

    @Test
    void shutdownRejectsAcceptedAndFutureWork() {
        FakeAdministration administration = new FakeAdministration(
                Set.of(A, B, C), Set.of(D, E), Set.of(A, B, C, D, E));
        administration.leader = null;
        var executor = new RebalanceExecutor(administration, policy());
        var target = target(Set.of(A, B, F), Set.of(D, E));
        var accepted = executor.submit(target);
        executor.close();
        assertEquals(RebalanceFailure.Reason.SERVER_STOPPED, reason(accepted));
        assertEquals(RebalanceFailure.Reason.SERVER_STOPPED,
                reason(executor.submit(target)));
    }

    private static RebalanceExecutionPolicy policy() {
        return new RebalanceExecutionPolicy(2, 2, Duration.ofMillis(10),
                Duration.ofSeconds(1), Duration.ofSeconds(1),
                Duration.ofSeconds(1), Duration.ofSeconds(2));
    }

    private static GroupPlacementTarget target(Set<NodeId> voters, Set<NodeId> learners) {
        return new GroupPlacementTarget(GROUP, voters, learners);
    }

    private static RebalanceFailure.Reason reason(CompletableFuture<?> result) {
        ExecutionException failure = assertThrows(ExecutionException.class,
                () -> result.get(5, TimeUnit.SECONDS));
        return ((RebalanceFailure) failure.getCause()).reason();
    }

    private static void await(java.util.function.BooleanSupplier condition) throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (!condition.getAsBoolean() && System.nanoTime() < deadline) {
            Thread.sleep(10);
        }
        assertTrue(condition.getAsBoolean());
    }

    private static final class FakeAdministration implements RebalanceAdministration {
        private GroupMembershipConfig membership;
        private final Set<NodeId> hosted;
        private final Set<NodeId> unavailable = java.util.concurrent.ConcurrentHashMap.newKeySet();
        private final Map<NodeId, Long> match = new HashMap<>();
        private final java.util.List<String> events = new java.util.concurrent.CopyOnWriteArrayList<>();
        private volatile NodeId leader = A;
        private volatile boolean deferCatchUp;
        private volatile boolean responseLostAfterReplacement;
        private volatile boolean observationTimeout;
        private volatile boolean membershipBusy;
        private volatile int replacements;

        private FakeAdministration(Set<NodeId> voters, Set<NodeId> learners,
                                   Set<NodeId> hosted) {
            membership = new GroupMembershipConfig(voters, learners);
            this.hosted = new HashSet<>(hosted);
            for (NodeId node : Set.of(A, B, C, D, E, F)) {
                match.put(node, 10L);
            }
        }

        @Override
        public synchronized RebalanceObservation observe(GroupId groupId) {
            if (observationTimeout) {
                throw new RebalanceFailure(RebalanceFailure.Reason.TIMEOUT);
            }
            Map<NodeId, ReplicaObservation> nodes = new HashMap<>();
            for (NodeId node : Set.of(A, B, C, D, E, F)) {
                nodes.put(node, new ReplicaObservation(node, !unavailable.contains(node),
                        hosted.contains(node),
                        match.get(node), hosted.contains(node)));
            }
            return new RebalanceObservation(groupId,
                    new GroupMembership(new StableMembership(membership), 0),
                    leader, 10, membershipBusy, nodes);
        }

        @Override
        public synchronized CompletionStage<Void> ensureReplica(GroupId groupId, NodeId nodeId) {
            hosted.add(nodeId);
            events.add("ensure:" + nodeId.value());
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public synchronized CompletionStage<Void> addLearner(GroupId groupId, NodeId nodeId) {
            Set<NodeId> learners = new HashSet<>(membership.learners());
            learners.add(nodeId);
            membership = new GroupMembershipConfig(membership.voters(), learners);
            if (deferCatchUp) {
                match.put(nodeId, -1L);
            }
            events.add("add:" + nodeId.value());
            return CompletableFuture.completedFuture(null);
        }

        synchronized boolean hasLearner(NodeId nodeId) {
            return membership.learners().contains(nodeId);
        }

        synchronized Set<NodeId> voters() {
            return membership.voters();
        }

        synchronized void catchUp(NodeId nodeId) {
            match.put(nodeId, 10L);
        }

        @Override
        public synchronized CompletionStage<Void> addVoter(GroupId groupId, NodeId nodeId) {
            Set<NodeId> voters = new HashSet<>(membership.voters());
            Set<NodeId> learners = new HashSet<>(membership.learners());
            voters.add(nodeId);
            learners.remove(nodeId);
            membership = new GroupMembershipConfig(voters, learners);
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public synchronized CompletionStage<Void> replaceVoter(GroupId groupId, NodeId source,
                NodeId target, boolean retainSourceAsLearner) {
            replacements++;
            Set<NodeId> voters = new HashSet<>(membership.voters());
            Set<NodeId> learners = new HashSet<>(membership.learners());
            voters.remove(source);
            voters.add(target);
            learners.remove(target);
            if (retainSourceAsLearner) {
                learners.add(source);
            }
            membership = new GroupMembershipConfig(voters, learners);
            events.add("replace:" + source.value() + ":" + target.value());
            if (responseLostAfterReplacement) {
                responseLostAfterReplacement = false;
                return CompletableFuture.failedFuture(
                        new RebalanceFailure(RebalanceFailure.Reason.TIMEOUT));
            }
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public synchronized CompletionStage<Void> removeVoter(GroupId groupId, NodeId nodeId) {
            Set<NodeId> voters = new HashSet<>(membership.voters());
            voters.remove(nodeId);
            membership = new GroupMembershipConfig(voters, membership.learners());
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public CompletionStage<Void> transferLeadership(GroupId groupId, NodeId nodeId) {
            leader = nodeId;
            events.add("transfer:" + nodeId.value());
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public synchronized CompletionStage<Void> removeLearner(GroupId groupId, NodeId nodeId) {
            Set<NodeId> learners = new HashSet<>(membership.learners());
            learners.remove(nodeId);
            membership = new GroupMembershipConfig(membership.voters(), learners);
            events.add("remove:" + nodeId.value());
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public synchronized CompletionStage<Void> destroyReplica(GroupId groupId, NodeId nodeId) {
            hosted.remove(nodeId);
            events.add("destroy:" + nodeId.value());
            return CompletableFuture.completedFuture(null);
        }
    }
}

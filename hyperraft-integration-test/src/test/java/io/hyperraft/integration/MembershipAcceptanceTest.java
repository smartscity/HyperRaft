package io.hyperraft.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.log.LogEntryKind;
import io.hyperraft.core.membership.model.GroupMembership;
import io.hyperraft.core.membership.model.JointMembership;
import io.hyperraft.core.membership.model.StableMembership;
import io.hyperraft.runtime.failure.RuntimeFailure;
import io.hyperraft.runtime.membership.MembershipView;
import io.hyperraft.storage.log.ConfigurationCodec;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.locks.LockSupport;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Exercises membership changes over the existing real Aeron fault harness.
 */
final class MembershipAcceptanceTest {
    private static final GroupId GROUP = new GroupId("membership-acceptance");

    @TempDir Path temporary;

    @Test
    void learnerDoesNotBlockCommitAndPromotionUsesJointConsensus() throws Exception {
        try (FaultClusterHarness cluster = new FaultClusterHarness(
                "HR-MEMBER-001-005", temporary, 4, 3, List.of(GROUP))) {
            cluster.start();
            int leader = awaitConverged(cluster, 3);
            int learner = 3;
            assertFalse(cluster.view(learner, GROUP).role()
                    == io.hyperraft.consensus.leadership.ReplicaRole.LEADER);
            cluster.isolate(learner);
            var added = await(cluster, cluster.server(leader).addLearner(GROUP,
                    cluster.node(learner)));
            assertTrue(added.configuration() instanceof StableMembership);
            assertFalse(added.isVoter(cluster.node(learner)));
            cluster.write(GROUP, new byte[] {1});
            cluster.heal();
            var promoted = await(cluster, cluster.server(leader).promoteLearner(GROUP,
                    cluster.node(learner)));
            assertTrue(promoted.isVoter(cluster.node(learner)));
            cluster.await("learner promotion replicated", GROUP,
                    () -> cluster.server(learner).queryMembership(GROUP).isVoter(
                            cluster.node(learner)));
            cluster.write(GROUP, new byte[] {2});
            assertEquals(4, promoted.configuration().voters().size());
        }
    }

    @Test
    void isolatedLearnerNeverCampaignsOrBecomesLeader() {
        try (FaultClusterHarness cluster = new FaultClusterHarness(
                "HR-MEMBER-001", temporary, 4, 3, List.of(GROUP))) {
            cluster.start();
            int leader = awaitConverged(cluster, 3);
            cluster.isolate(3);
            long term = cluster.view(3, GROUP).currentTerm();
            LockSupport.parkNanos(Duration.ofMillis(1200).toNanos());
            assertEquals(io.hyperraft.consensus.leadership.ReplicaRole.FOLLOWER,
                    cluster.view(3, GROUP).role());
            assertEquals(term, cluster.view(3, GROUP).currentTerm());
            assertTrue(cluster.leader(GROUP) >= 0);
        }
    }

    @Test
    void currentLeaderStepsDownAfterItsRemovalCommits() throws Exception {
        try (FaultClusterHarness cluster = new FaultClusterHarness(
                "HR-MEMBER-006", temporary, 3, List.of(GROUP))) {
            cluster.start();
            int leader = awaitConverged(cluster, 3);
            var removed = await(cluster, cluster.server(leader).removeVoter(GROUP,
                    cluster.node(leader)));
            assertFalse(removed.isVoter(cluster.node(leader)));
            cluster.await("removed Leader stepped down", GROUP,
                    () -> cluster.view(leader, GROUP).role()
                            != io.hyperraft.consensus.leadership.ReplicaRole.LEADER);
            cluster.await("remaining voters elect a Leader", GROUP,
                    () -> cluster.leader(GROUP) >= 0 && cluster.leader(GROUP) != leader);
        }
    }

    @Test
    void duplicateRequestIsIdempotentAndCatchUpSerializesChanges() throws Exception {
        try (FaultClusterHarness cluster = new FaultClusterHarness(
                "HR-MEMBER-007", temporary, 4, 3, List.of(GROUP))) {
            cluster.start();
            int leader = awaitConverged(cluster, 3);
            var added = await(cluster, cluster.server(leader).addLearner(GROUP,
                    cluster.node(3)));
            var duplicate = await(cluster, cluster.server(leader).addLearner(GROUP,
                    cluster.node(3)));
            assertEquals(added.configurationLogIndex(), duplicate.configurationLogIndex());

            cluster.isolate(3);
            cluster.write(GROUP, new byte[] {9});
            var pending = cluster.server(leader).promoteLearner(GROUP, cluster.node(3));
            cluster.await("membership catch-up view", GROUP, () -> {
                var operation = cluster.server(leader).membershipView(GROUP).operation();
                return operation != null
                        && operation.phase() == MembershipView.Phase.CATCHING_UP;
            });
            var operation = cluster.server(leader).membershipView(GROUP).operation();
            assertEquals(cluster.node(3), operation.target());
            assertTrue(operation.requiredIndex() > operation.matchIndex());
            var rejected = cluster.server(leader).removeLearner(GROUP, cluster.node(3));
            ExecutionException failure = assertThrows(ExecutionException.class,
                    () -> rejected.get(5, TimeUnit.SECONDS));
            assertEquals(RuntimeFailure.Reason.MEMBERSHIP_CHANGE_IN_PROGRESS,
                    ((RuntimeFailure) failure.getCause()).reason());
            assertFalse(pending.isDone());
            cluster.heal();
            assertTrue(await(cluster, pending).isVoter(cluster.node(3)));
            assertEquals(null, cluster.server(leader).membershipView(GROUP).operation());
        }
    }

    @Test
    void removingLearnerKeepsVoterQuorumAndStopsItsSession() throws Exception {
        try (FaultClusterHarness cluster = new FaultClusterHarness(
                "HR-MEMBER-002", temporary, 4, 3, List.of(GROUP))) {
            cluster.start();
            int leader = awaitConverged(cluster, 3);
            await(cluster, cluster.server(leader).addLearner(GROUP, cluster.node(3)));
            var removed = await(cluster, cluster.server(leader).removeLearner(GROUP,
                    cluster.node(3)));
            assertFalse(removed.configuration().participants().contains(cluster.node(3)));
            assertEquals(null, cluster.server(leader).replica(GROUP).progress(cluster.node(3)));
            cluster.write(GROUP, new byte[] {7});
        }
    }

    @Test
    void membershipChangesStayWithinTheirGroup() throws Exception {
        GroupId other = new GroupId("other-membership-group");
        try (FaultClusterHarness cluster = new FaultClusterHarness(
                "HR-MEMBER-MULTI", temporary, 4, 3, List.of(GROUP, other))) {
            cluster.start();
            int leader = awaitConverged(cluster, 3);
            var otherBefore = cluster.server(leader).queryMembership(other);
            var changed = await(cluster, cluster.server(leader).addLearner(GROUP,
                    cluster.node(3)));
            assertTrue(changed.configuration().participants().contains(cluster.node(3)));
            assertEquals(otherBefore, cluster.server(leader).queryMembership(other));
            cluster.write(other, new byte[] {5});
            assertEquals(otherBefore, cluster.server(leader).queryMembership(other));
        }
    }

    @Test
    void addVoterStagesAbsentNodeAsLearnerBeforeJoint() throws Exception {
        try (FaultClusterHarness cluster = new FaultClusterHarness(
                "HR-MEMBER-ADD-VOTER", temporary, 4, 3, List.of(GROUP))) {
            cluster.start();
            int leader = awaitConverged(cluster, 3);
            var finished = await(cluster, cluster.server(leader).addVoter(GROUP,
                    cluster.node(3)));
            assertTrue(finished.isVoter(cluster.node(3)));
            ConfigurationCodec codec = new ConfigurationCodec();
            var entries = java.util.stream.LongStream.rangeClosed(1,
                            cluster.view(leader, GROUP).lastLogIndex())
                    .mapToObj(index -> cluster.server(leader).replica(GROUP).entry(index)
                            .orElseThrow())
                    .filter(entry -> entry.kind() == LogEntryKind.CONFIGURATION)
                    .map(entry -> codec.decode(entry.payload()))
                    .toList();
            assertEquals(3, entries.size());
            assertTrue(entries.get(0) instanceof StableMembership first
                    && first.learners().contains(cluster.node(3))
                    && !first.voters().contains(cluster.node(3)));
            assertTrue(entries.get(1) instanceof JointMembership);
            assertTrue(entries.get(2) instanceof StableMembership last
                    && last.voters().contains(cluster.node(3)));
        }
    }

    @Test
    void replacingOneVoterRetainsThreeVotersAndCanSwapSourceToLearner()
            throws Exception {
        try (FaultClusterHarness cluster = new FaultClusterHarness(
                "HR-REBALANCE-REPLACE", temporary, 5, 3, List.of(GROUP))) {
            cluster.start();
            int leader = awaitConverged(cluster, 3);
            int source = java.util.stream.IntStream.range(0, 3)
                    .filter(index -> index != leader).findFirst().orElseThrow();
            await(cluster, cluster.server(leader).addLearner(GROUP, cluster.node(3)));
            await(cluster, cluster.server(leader).addLearner(GROUP, cluster.node(4)));
            var replaced = await(cluster, cluster.server(leader).replaceVoter(
                    GROUP, cluster.node(source), cluster.node(3), true));
            assertTrue(replaced.configuration() instanceof StableMembership);
            assertEquals(3, replaced.configuration().voters().size());
            assertEquals(2, replaced.configuration().learners().size());
            assertTrue(replaced.isVoter(cluster.node(3)));
            assertTrue(replaced.configuration().learners().contains(cluster.node(source)));

            ConfigurationCodec codec = new ConfigurationCodec();
            var changes = java.util.stream.LongStream.rangeClosed(1,
                            cluster.view(leader, GROUP).lastLogIndex())
                    .mapToObj(index -> cluster.server(leader).replica(GROUP).entry(index)
                            .orElseThrow())
                    .filter(entry -> entry.kind() == LogEntryKind.CONFIGURATION)
                    .map(entry -> codec.decode(entry.payload()))
                    .toList();
            assertEquals(4, changes.size());
            assertTrue(changes.get(2) instanceof JointMembership);
            assertTrue(changes.get(3) instanceof StableMembership);
        }
    }

    @Test
    void leadershipTransfersOnlyAfterTargetIsCaughtUpAndObservedLeader()
            throws Exception {
        try (FaultClusterHarness cluster = new FaultClusterHarness(
                "HR-REBALANCE-TRANSFER", temporary, 3, List.of(GROUP))) {
            cluster.start();
            int leader = awaitConverged(cluster, 3);
            int target = java.util.stream.IntStream.range(0, 3)
                    .filter(index -> index != leader).findFirst().orElseThrow();
            var ticket = prepareTransfer(cluster, leader, target, Duration.ofSeconds(5));
            cluster.server(leader).replica(GROUP).transfers()
                    .start(ticket, Duration.ofSeconds(5).toNanos()).get(10, TimeUnit.SECONDS);
            cluster.await("target elected after transfer", GROUP,
                    () -> cluster.leader(GROUP) == target);
            cluster.write(GROUP, new byte[] {42});
            var proof = cluster.server(target).replica(GROUP).transfers()
                    .confirm(java.util.UUID.randomUUID(), ticket.sourceTerm(), null, null,
                            Duration.ofSeconds(3).toNanos()).get(5, TimeUnit.SECONDS);
            assertTrue(proof.fences(ticket));
        }
    }

    @Test
    void leadershipTransferRejectsLearnerAndDoesNotElectPartitionedVoter()
            throws Exception {
        try (FaultClusterHarness cluster = new FaultClusterHarness(
                "HR-REBALANCE-TRANSFER-FAIL", temporary, 4, 3, List.of(GROUP))) {
            cluster.start();
            int leader = awaitConverged(cluster, 3);
            var learnerFailure = assertThrows(ExecutionException.class,
                    () -> prepareTransfer(cluster, leader, 3, Duration.ofSeconds(5)));
            assertEquals(io.hyperraft.runtime.replica.transfer.TransferFailure.Reason.PRECONDITION_CHANGED,
                    ((io.hyperraft.runtime.replica.transfer.TransferFailure) learnerFailure.getCause()).reason());

            int target = java.util.stream.IntStream.range(0, 3)
                    .filter(index -> index != leader).findFirst().orElseThrow();
            var ticket = prepareTransfer(cluster, leader, target, Duration.ofSeconds(2));
            cluster.isolate(target);
            cluster.write(GROUP, new byte[] {11});
            var transfer = cluster.server(leader).replica(GROUP).transfers();
            transfer.start(ticket, Duration.ofSeconds(2).toNanos()).get(5, TimeUnit.SECONDS);
            cluster.await("uncaught-up transfer expires without election trigger", GROUP, () -> {
                try {
                    return transfer.inspect(ticket).get(3, TimeUnit.SECONDS).phase()
                            == io.hyperraft.core.leadership.TransferObservation.Phase.CLOSED;
                } catch (Exception unavailable) {
                    return false;
                }
            });
            assertEquals(io.hyperraft.core.leadership.TransferReceipt.Kind.SOURCE_CLOSED_NO_TRIGGER,
                    transfer.retireSource(ticket, java.util.UUID.randomUUID(), java.util.UUID.randomUUID())
                            .get(5, TimeUnit.SECONDS).kind());
            assertFalse(cluster.view(target, GROUP).role()
                    == io.hyperraft.consensus.leadership.ReplicaRole.LEADER);
        }
    }

    private static io.hyperraft.core.leadership.TransferTicket prepareTransfer(
            FaultClusterHarness cluster, int source, int target, Duration budget) throws Exception {
        var sourceServer = cluster.server(source);
        var incarnation = cluster.server(target).replica(GROUP).stateSample().incarnation();
        var intent = new io.hyperraft.core.leadership.TransferIntent(java.util.UUID.randomUUID(),
                cluster.node(target), new io.hyperraft.core.leadership.ReplicaIncarnation(incarnation),
                io.hyperraft.core.leadership.TransferIntent.digest(sourceServer.config().clusterId(), GROUP,
                        cluster.node(target), io.hyperraft.core.leadership.TransferPurpose.TRANSFER),
                io.hyperraft.core.leadership.TransferPurpose.TRANSFER, null);
        return sourceServer.replica(GROUP).transfers().prepare(intent, budget.toNanos())
                .get(5, TimeUnit.SECONDS);
    }

    private static GroupMembership await(FaultClusterHarness cluster,
                                          CompletableFuture<GroupMembership> operation)
            throws Exception {
        try {
            return operation.get(20, TimeUnit.SECONDS);
        } catch (Exception failure) {
            throw new AssertionError(cluster.diagnostics("membership operation", GROUP), failure);
        }
    }

    private static int awaitConverged(FaultClusterHarness cluster, int voters) {
        cluster.await("initial voter convergence", GROUP, () -> {
            int leader = cluster.leader(GROUP);
            if (leader < 0 || cluster.view(leader, GROUP).commitIndex() < 1) {
                return false;
            }
            var leaderView = cluster.view(leader, GROUP);
            for (int index = 0; index < voters; index++) {
                var view = cluster.view(index, GROUP);
                if (view.commitIndex() < 1
                        || view.currentTerm() != leaderView.currentTerm()
                        || !cluster.node(leader).equals(view.leaderId())) {
                    return false;
                }
            }
            return true;
        });
        return cluster.leader(GROUP);
    }
}

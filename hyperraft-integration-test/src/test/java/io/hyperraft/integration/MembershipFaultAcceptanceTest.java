package io.hyperraft.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.log.LogEntryKind;
import io.hyperraft.core.membership.model.JointMembership;
import io.hyperraft.core.membership.model.StableMembership;
import io.hyperraft.runtime.failure.RuntimeFailure;
import io.hyperraft.runtime.peer.RaftPeerCodec;
import io.hyperraft.storage.log.ConfigurationCodec;
import io.hyperraft.transport.peer.MessageType;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Holds real Aeron replicas at Joint configuration boundaries with peer faults.
 */
final class MembershipFaultAcceptanceTest {
    private static final GroupId GROUP = new GroupId("membership-fault");

    @TempDir Path temporary;

    @Test
    void oldMajorityAloneCannotCommitJointOrConfirmReadIndex() throws Exception {
        try (FaultClusterHarness cluster = new FaultClusterHarness(
                "HR-MEMBER-005", temporary, 3, List.of(GROUP))) {
            cluster.start();
            int leader = converged(cluster, 3);
            int isolated = (leader + 1) % 3;
            cluster.isolate(isolated);
            var change = cluster.server(leader).removeVoter(GROUP, cluster.node(leader));
            cluster.await("Joint appended", GROUP,
                    () -> cluster.server(leader).queryMembership(GROUP).configuration()
                            instanceof JointMembership);
            long jointIndex = cluster.server(leader).queryMembership(GROUP)
                    .configurationLogIndex();
            assertFalse(change.isDone());
            assertTrue(cluster.view(leader, GROUP).commitIndex() < jointIndex);

            var read = cluster.server(leader).replica(GROUP).readIndex(
                    System.nanoTime() + Duration.ofMillis(800).toNanos());
            ExecutionException failure = assertThrows(ExecutionException.class,
                    () -> read.get(5, TimeUnit.SECONDS));
            assertEquals(RuntimeFailure.Reason.TIMEOUT,
                    ((RuntimeFailure) failure.getCause()).reason());
            cluster.heal();
            var completed = change.get(20, TimeUnit.SECONDS);
            assertFalse(completed.isVoter(cluster.node(leader)));
        }
    }

    @Test
    void newLeaderFinishesCommittedJointAfterOldLeaderStops() throws Exception {
        try (FaultClusterHarness cluster = new FaultClusterHarness(
                "HR-MEMBER-009", temporary, 4, 3, List.of(GROUP))) {
            cluster.start();
            int leader = converged(cluster, 3);
            int learner = 3;
            cluster.server(leader).addLearner(GROUP, cluster.node(learner))
                    .get(20, TimeUnit.SECONDS);
            cluster.await("Learner caught up", GROUP,
                    () -> cluster.progress(leader, GROUP, learner) != null
                            && cluster.progress(leader, GROUP, learner).matchIndex()
                                    >= cluster.view(leader, GROUP).commitIndex());
            ConfigurationCodec codec = new ConfigurationCodec();
            cluster.drop(envelope -> envelope.message().type() == MessageType.REPLICATION
                    && RaftPeerCodec.replication(envelope.message().payload()).entries().stream()
                    .filter(entry -> entry.kind() == LogEntryKind.CONFIGURATION)
                    .map(entry -> codec.decode(entry.payload()))
                    .anyMatch(configuration -> configuration instanceof StableMembership stable
                            && stable.voters().contains(cluster.node(learner))));

            var operation = cluster.server(leader).promoteLearner(GROUP, cluster.node(learner));
            cluster.await("Joint replicated to peers", GROUP,
                    () -> cluster.server(leader).queryMembership(GROUP).isVoter(
                            cluster.node(learner))
                            && cluster.server(leader).queryMembership(GROUP).configuration()
                                    instanceof StableMembership
                            && cluster.view(leader, GROUP).commitIndex()
                                    < cluster.server(leader).queryMembership(GROUP)
                                            .configurationLogIndex());
            cluster.stopNode(leader);
            cluster.clearRules();
            cluster.await("new Leader finishes Joint", GROUP, () -> {
                int next = cluster.leader(GROUP);
                return next >= 0 && next != leader
                        && cluster.server(next).queryMembership(GROUP).configuration()
                                instanceof StableMembership
                        && cluster.server(next).queryMembership(GROUP).isVoter(
                                cluster.node(learner))
                        && cluster.view(next, GROUP).commitIndex()
                                >= cluster.server(next).queryMembership(GROUP)
                                        .configurationLogIndex();
            });
            assertTrue(operation.isCompletedExceptionally());
            cluster.startNode(leader);
            cluster.await("old Leader rejoins final config", GROUP,
                    () -> cluster.server(leader).queryMembership(GROUP).isVoter(
                            cluster.node(learner)));
        }
    }

    private static int converged(FaultClusterHarness cluster, int voters) {
        cluster.await("initial voter convergence", GROUP, () -> {
            int leader = cluster.leader(GROUP);
            if (leader < 0 || cluster.view(leader, GROUP).commitIndex() < 1) {
                return false;
            }
            var leaderView = cluster.view(leader, GROUP);
            for (int node = 0; node < voters; node++) {
                var view = cluster.view(node, GROUP);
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

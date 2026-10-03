package io.hyperraft.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.hyperraft.storage.log.FileLogStorage;
import io.hyperraft.core.log.LogEntryKind;
import io.hyperraft.core.membership.model.JointMembership;
import io.hyperraft.core.membership.model.StableMembership;
import io.hyperraft.runtime.peer.RaftPeerCodec;
import io.hyperraft.storage.log.ConfigurationCodec;
import io.hyperraft.transport.peer.MessageType;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Verifies that a newly added Learner catches up through InstallSnapshot.
 */
final class MembershipSnapshotAcceptanceTest {
    @TempDir Path temporary;

    @Test
    void learnerInstallsSnapshotWithMembershipAndResumesTail() throws Exception {
        try (RaftClusterHarness cluster = new RaftClusterHarness(temporary, 4, 3, 100_000)) {
            cluster.startCluster();
            int leader = cluster.awaitLeader();
            cluster.await(Duration.ofSeconds(20),
                    () -> cluster.nodeView(leader).commitIndex() >= 1);
            int learner = 3;
            cluster.stopNode(learner);
            var added = cluster.server(leader).addLearner(RaftClusterHarness.GROUP,
                    cluster.nodeId(learner)).get(20, TimeUnit.SECONDS);
            assertFalse(added.isVoter(cluster.nodeId(learner)));

            List<Long> amounts = new ArrayList<>();
            for (long amount = 1; amount <= 12; amount++) {
                cluster.writeLocally(leader, amount);
                amounts.add(amount);
            }
            var snapshot = cluster.captureSnapshot(leader);
            assertEquals(added.configuration(), snapshot.membership().configuration());
            assertTrue(snapshot.payloadLength() > 3 * 32 * 1024);
            long boundary = snapshot.snapshot().lastIncludedIndex();
            for (long amount = 13; amount <= 15; amount++) {
                cluster.writeLocally(leader, amount);
                amounts.add(amount);
            }
            cluster.startNode(learner);
            cluster.await(Duration.ofSeconds(20),
                    () -> cluster.counter(learner).observedValue() == 120);
            assertEquals(amounts, cluster.counter(learner).appliedAmounts());
            assertEquals(snapshot.membership().configuration(),
                    cluster.server(learner).queryMembership(RaftClusterHarness.GROUP)
                            .configuration());
            FileLogStorage recovered = new FileLogStorage(temporary.resolve("storage"),
                    cluster.nodeId(learner), RaftClusterHarness.GROUP);
            assertTrue(recovered.boundaryIndex() >= boundary);
        }
    }

    @Test
    void snapshotAtCommittedJointBoundaryCarriesJointRule() throws Exception {
        try (FaultNetwork network = new FaultNetwork();
                RaftClusterHarness cluster = new RaftClusterHarness(
                        temporary, 4, 3, 0, network)) {
            cluster.startCluster();
            int leader = cluster.awaitLeader();
            cluster.await(Duration.ofSeconds(20),
                    () -> cluster.nodeView(leader).commitIndex() >= 1);
            int learner = 3;
            cluster.server(leader).addLearner(RaftClusterHarness.GROUP,
                    cluster.nodeId(learner)).get(20, TimeUnit.SECONDS);
            cluster.await(Duration.ofSeconds(20),
                    () -> cluster.server(leader).replica(RaftClusterHarness.GROUP)
                            .progress(cluster.nodeId(learner)) != null
                            && cluster.server(leader).replica(RaftClusterHarness.GROUP)
                                    .progress(cluster.nodeId(learner)).matchIndex()
                                    >= cluster.nodeView(leader).commitIndex());
            ConfigurationCodec codec = new ConfigurationCodec();
            network.drop(envelope -> envelope.message().type() == MessageType.REPLICATION
                    && RaftPeerCodec.replication(envelope.message().payload()).entries().stream()
                    .filter(entry -> entry.kind() == LogEntryKind.CONFIGURATION)
                    .map(entry -> codec.decode(entry.payload()))
                    .anyMatch(configuration -> configuration instanceof StableMembership stable
                            && stable.voters().contains(cluster.nodeId(learner))));
            cluster.server(leader).promoteLearner(RaftClusterHarness.GROUP,
                    cluster.nodeId(learner));
            cluster.await(Duration.ofSeconds(20), () -> {
                var membership = cluster.server(leader).queryMembership(RaftClusterHarness.GROUP);
                return membership.configuration() instanceof StableMembership
                        && membership.isVoter(cluster.nodeId(learner))
                        && cluster.nodeView(leader).commitIndex()
                                < membership.configurationLogIndex()
                        && cluster.applyView(leader).appliedIndex()
                                == membership.configurationLogIndex() - 1;
            });
            var captured = cluster.captureSnapshot(leader);
            assertTrue(captured.membership().configuration() instanceof JointMembership);
            assertEquals(captured.snapshot().lastIncludedIndex(),
                    cluster.applyView(leader).appliedIndex());
        }
    }
}

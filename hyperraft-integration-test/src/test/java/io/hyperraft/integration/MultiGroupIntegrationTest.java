package io.hyperraft.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.aeron.Aeron;
import io.aeron.Publication;
import io.hyperraft.consensus.election.Vote;
import io.hyperraft.consensus.election.VotePhase;
import io.hyperraft.consensus.leadership.ReplicaRole;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.protocol.ReplicationResult;
import io.hyperraft.runtime.config.ElectionConfig;
import io.hyperraft.runtime.peer.RaftPeerCodec;
import io.hyperraft.runtime.replica.ReplicaRuntime;
import io.hyperraft.runtime.replica.ReplicaView;
import io.hyperraft.server.HyperRaftServer;
import io.hyperraft.transport.peer.MessageType;
import io.hyperraft.transport.peer.PeerMessage;
import io.hyperraft.transport.peer.PeerProtocolCodec;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.locks.LockSupport;
import java.util.stream.Collectors;
import org.agrona.concurrent.UnsafeBuffer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MultiGroupIntegrationTest {
    private static final GroupId A = new GroupId("group-a");
    private static final GroupId B = new GroupId("group-b");
    private static final GroupId UNKNOWN = new GroupId("group-x");
    private static final Duration WAIT = Duration.ofSeconds(12);
    private static final ElectionConfig TIMING = new ElectionConfig(
            Duration.ofMillis(350), Duration.ofMillis(700), Duration.ofMillis(80));

    @Test
    void threeNodesElectOneLeaderPerGroup(@TempDir Path temporary) {
        try (ClusterHarness cluster = cluster(temporary, TIMING)) {
            cluster.startAll();
            cluster.await(() -> converged(cluster, A) && converged(cluster, B), WAIT);
            for (int index = 0; index < 3; index++) {
                assertEquals(2, cluster.server(index).replicas().size());
                assertNotEquals(cluster.server(index).replica(A),
                        cluster.server(index).replica(B));
            }
            assertTrue(cluster.leaderIndex(A) >= 0);
            assertTrue(cluster.leaderIndex(B) >= 0);
        }
    }

    @Test
    void higherTermInOneGroupLeavesOtherGroupUntouched(@TempDir Path temporary) {
        try (ClusterHarness cluster = cluster(temporary, TIMING)) {
            cluster.startAll();
            cluster.await(() -> converged(cluster, A) && converged(cluster, B), WAIT);
            int target = cluster.leaderIndex(A);
            int source = (target + 1) % 3;
            ReplicaView beforeB = cluster.server(target).view(B);
            long higher = cluster.server(target).view(A).currentTerm() + 100;
            send(cluster, target, new PeerMessage(MessageType.REPLICATION_RESULT, 9001,
                    ClusterHarness.CLUSTER, A, cluster.id(source),
                    RaftPeerCodec.encode(new ReplicationResult(higher, false))));
            cluster.await(() -> cluster.server(target).view(A).currentTerm() >= higher
                    && cluster.server(target).view(A).role() == ReplicaRole.FOLLOWER,
                    Duration.ofSeconds(3));
            assertEquals(beforeB.currentTerm(), cluster.server(target).view(B).currentTerm());
            assertEquals(beforeB.role(), cluster.server(target).view(B).role());
            assertEquals(beforeB.leaderId(), cluster.server(target).view(B).leaderId());
        }
    }

    @Test
    void reelectionInOneGroupDoesNotDisturbOtherLeader(@TempDir Path temporary) {
        try (ClusterHarness cluster = cluster(temporary, TIMING)) {
            cluster.startAll();
            cluster.await(() -> converged(cluster, A) && converged(cluster, B), WAIT);
            int oldLeader = cluster.leaderIndex(A);
            int source = (oldLeader + 1) % 3;
            long higher = cluster.server(oldLeader).view(A).currentTerm() + 100;
            Map<NodeId, ReplicaView> beforeB = snapshots(cluster, B);
            send(cluster, oldLeader, new PeerMessage(MessageType.REPLICATION_RESULT, 9002,
                    ClusterHarness.CLUSTER, A, cluster.id(source),
                    RaftPeerCodec.encode(new ReplicationResult(higher, false))));
            cluster.await(() -> cluster.server(oldLeader).view(A).currentTerm() >= higher,
                    Duration.ofSeconds(3));
            cluster.await(() -> converged(cluster, A)
                    && cluster.server(cluster.leaderIndex(A)).view(A).currentTerm() > higher,
                    WAIT);
            long observationEnds = System.nanoTime() + Duration.ofMillis(600).toNanos();
            while (System.nanoTime() < observationEnds) {
                assertTrue(converged(cluster, B));
                for (ReplicaView before : beforeB.values()) {
                    ReplicaView after = cluster.server(index(before.nodeId())).view(B);
                    assertEquals(before.currentTerm(), after.currentTerm());
                    assertEquals(before.role(), after.role());
                    assertEquals(before.leaderId(), after.leaderId());
                }
                LockSupport.parkNanos(Duration.ofMillis(20).toNanos());
            }
        }
    }

    @Test
    void electionMetadataRecoversIndependentlyAfterRestart(@TempDir Path temporary) {
        ElectionConfig quiet = new ElectionConfig(Duration.ofSeconds(20),
                Duration.ofSeconds(25), Duration.ofMillis(100));
        try (ClusterHarness cluster = cluster(temporary, quiet)) {
            cluster.start(0);
            send(cluster, 0, new PeerMessage(MessageType.VOTE, 9101,
                    ClusterHarness.CLUSTER, A, cluster.id(1),
                    RaftPeerCodec.encode(new Vote(100, cluster.id(1), 0, 0,
                            VotePhase.ELECTION))));
            send(cluster, 0, new PeerMessage(MessageType.VOTE, 9102,
                    ClusterHarness.CLUSTER, B, cluster.id(2),
                    RaftPeerCodec.encode(new Vote(200, cluster.id(2), 0, 0,
                            VotePhase.ELECTION))));
            cluster.await(() -> cluster.server(0).view(A).currentTerm() == 100
                    && cluster.id(1).equals(cluster.server(0).view(A).votedFor())
                    && cluster.server(0).view(B).currentTerm() == 200
                    && cluster.id(2).equals(cluster.server(0).view(B).votedFor()),
                    Duration.ofSeconds(3));
            cluster.stop(0);
            cluster.start(0);
            assertEquals(100, cluster.server(0).view(A).currentTerm());
            assertEquals(cluster.id(1), cluster.server(0).view(A).votedFor());
            assertEquals(200, cluster.server(0).view(B).currentTerm());
            assertEquals(cluster.id(2), cluster.server(0).view(B).votedFor());
        }
    }

    @Test
    void unknownGroupIsRecordedWithoutCreatingOrChangingAReplica(@TempDir Path temporary) {
        try (ClusterHarness cluster = cluster(temporary, TIMING)) {
            cluster.startAll();
            cluster.await(() -> converged(cluster, A) && converged(cluster, B), WAIT);
            HyperRaftServer target = cluster.server(0);
            ReplicaView beforeA = target.view(A);
            ReplicaView beforeB = target.view(B);
            long rejected = target.unknownGroupMessages();
            send(cluster, 0, new PeerMessage(MessageType.VOTE, 9201,
                    ClusterHarness.CLUSTER, UNKNOWN, cluster.id(1),
                    RaftPeerCodec.encode(new Vote(1000, cluster.id(1), 0, 0,
                            VotePhase.ELECTION))));
            cluster.await(() -> target.unknownGroupMessages() > rejected,
                    Duration.ofSeconds(3));
            assertEquals(2, target.replicas().size());
            assertThrows(IllegalArgumentException.class, () -> target.replica(UNKNOWN));
            assertEquals(beforeA, target.view(A));
            assertEquals(beforeB, target.view(B));
            assertTrue(target.running());
        }
    }

    @Test
    void shutdownStopsAllGroupsAndReleasesServerThreads(@TempDir Path temporary) {
        try (ClusterHarness cluster = cluster(temporary, TIMING)) {
            cluster.startAll();
            cluster.await(() -> converged(cluster, A) && converged(cluster, B), WAIT);
            ReplicaRuntime a = cluster.server(0).replica(A);
            ReplicaRuntime b = cluster.server(0).replica(B);
            cluster.stop(0);
            assertFalse(a.running());
            assertFalse(b.running());
            long heartbeatsA = a.heartbeatBatches();
            long heartbeatsB = b.heartbeatBatches();
            long roundsA = a.view().electionRound();
            long roundsB = b.view().electionRound();
            LockSupport.parkNanos(Duration.ofMillis(750).toNanos());
            assertEquals(heartbeatsA, a.heartbeatBatches());
            assertEquals(heartbeatsB, b.heartbeatBatches());
            assertEquals(roundsA, a.view().electionRound());
            assertEquals(roundsB, b.view().electionRound());
            assertFalse(hasServerThreads("hyperraft-node-1-"));
            cluster.start(0);
            cluster.await(() -> converged(cluster, A) && converged(cluster, B), WAIT);
        }
        assertFalse(hasServerThreads("hyperraft-node-"));
    }

    private static ClusterHarness cluster(Path temporary, ElectionConfig timing) {
        return new ClusterHarness(temporary, 3, timing, List.of(A, B));
    }

    private static Map<NodeId, ReplicaView> snapshots(ClusterHarness cluster, GroupId groupId) {
        return cluster.activeViews(groupId).stream().collect(
                Collectors.toMap(ReplicaView::nodeId, view -> view));
    }

    private static boolean converged(ClusterHarness cluster, GroupId groupId) {
        List<ReplicaView> views = cluster.activeViews(groupId);
        int leaderIndex = cluster.leaderIndex(groupId);
        if (views.size() != 3 || leaderIndex < 0) {
            return false;
        }
        ReplicaView leader = cluster.server(leaderIndex).view(groupId);
        return views.stream().filter(view -> view.role() == ReplicaRole.LEADER).count() == 1
                && views.stream().allMatch(view -> view.currentTerm() == leader.currentTerm()
                        && leader.nodeId().equals(view.leaderId()));
    }

    private static void send(ClusterHarness cluster, int target, PeerMessage message) {
        try (Aeron aeron = Aeron.connect(new Aeron.Context()
                .aeronDirectoryName(cluster.aeronDirectory()));
             Publication publication = aeron.addPublication(
                     "aeron:udp?endpoint=" + cluster.endpoint(target).host() + ":"
                             + cluster.endpoint(target).port(), 2001)) {
            UnsafeBuffer bytes = new UnsafeBuffer(PeerProtocolCodec.encode(message));
            cluster.await(() -> publication.offer(bytes) > 0, Duration.ofSeconds(3));
        }
    }

    private static int index(NodeId nodeId) {
        return Integer.parseInt(nodeId.value().substring("node-".length())) - 1;
    }

    private static boolean hasServerThreads(String prefix) {
        return Thread.getAllStackTraces().keySet().stream().anyMatch(thread ->
                thread.isAlive() && thread.getName().startsWith(prefix));
    }
}

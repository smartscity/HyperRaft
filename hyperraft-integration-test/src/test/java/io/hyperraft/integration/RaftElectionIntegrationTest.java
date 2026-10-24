package io.hyperraft.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.aeron.Aeron;
import io.aeron.Publication;
import io.hyperraft.consensus.commit.Quorum;
import io.hyperraft.consensus.election.Vote;
import io.hyperraft.consensus.election.VotePhase;
import io.hyperraft.consensus.leadership.ReplicaRole;
import io.hyperraft.core.protocol.Replication;
import io.hyperraft.core.protocol.ReplicationResult;
import io.hyperraft.runtime.config.ElectionConfig;
import io.hyperraft.runtime.peer.RaftPeerCodec;
import io.hyperraft.runtime.replica.ReplicaView;
import io.hyperraft.transport.peer.MessageType;
import io.hyperraft.transport.peer.PeerMessage;
import io.hyperraft.transport.peer.PeerProtocolCodec;

import org.agrona.concurrent.UnsafeBuffer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.locks.LockSupport;

class RaftElectionIntegrationTest {
    private static final Duration WAIT = Duration.ofSeconds(12);
    private static final ElectionConfig TIMING =
            new ElectionConfig(
                    Duration.ofMillis(350), Duration.ofMillis(700), Duration.ofMillis(80));

    @Test
    void threeNodesElectOneLeaderAndHeartbeatsKeepItStable(@TempDir Path temporary) {
        try (ClusterHarness cluster = new ClusterHarness(temporary, 3, TIMING)) {
            cluster.startAll();
            cluster.await(() -> converged(cluster, 3), WAIT);
            int leader = cluster.leaderIndex();
            long term = cluster.server(leader).view().currentTerm();
            long[] followerRounds = new long[3];
            for (int index = 0; index < 3; index++) {
                followerRounds[index] = cluster.server(index).view().electionRound();
            }
            long observationEnds = System.nanoTime() + Duration.ofMillis(900).toNanos();
            while (System.nanoTime() < observationEnds) {
                assertTrue(converged(cluster, 3), cluster.activeViews().toString());
                assertEquals(leader, cluster.leaderIndex(), () -> cluster.activeViews().toString());
                assertEquals(
                        term,
                        cluster.server(leader).view().currentTerm(),
                        () -> cluster.activeViews().toString());
                for (int index = 0; index < 3; index++) {
                    if (index != leader) {
                        assertEquals(
                                followerRounds[index],
                                cluster.server(index).view().electionRound());
                    }
                }
                LockSupport.parkNanos(Duration.ofMillis(20).toNanos());
            }
        }
    }

    @Test
    void stoppedLeaderIsReplacedAndOldLeaderRejoinsAsFollower(@TempDir Path temporary) {
        try (ClusterHarness cluster = new ClusterHarness(temporary, 3, TIMING)) {
            cluster.startAll();
            cluster.await(() -> converged(cluster, 3), WAIT);
            int oldLeader = cluster.leaderIndex();
            long oldTerm = cluster.server(oldLeader).view().currentTerm();
            cluster.stop(oldLeader);
            cluster.await(
                    () ->
                            cluster.leaderIndex() >= 0
                                    && cluster.leaderIndex() != oldLeader
                                    && cluster.server(cluster.leaderIndex()).view().currentTerm()
                                            > oldTerm,
                    WAIT);
            int newLeader = cluster.leaderIndex();
            assertNotEquals(oldLeader, newLeader);
            cluster.start(oldLeader);
            cluster.await(
                    () ->
                            converged(cluster, 3)
                                    && cluster.leaderIndex() == newLeader
                                    && cluster.server(oldLeader).view().role()
                                            == ReplicaRole.FOLLOWER,
                    WAIT);
            assertEquals(cluster.id(newLeader), cluster.server(oldLeader).view().leaderId());
        }
    }

    @Test
    void loneVoterCannotElectLeader(@TempDir Path temporary) {
        try (ClusterHarness cluster = new ClusterHarness(temporary, 3, TIMING)) {
            cluster.start(0);
            cluster.await(
                    () -> cluster.server(0).view().electionRound() >= 2, Duration.ofSeconds(4));
            long observationEnds = System.nanoTime() + Duration.ofMillis(900).toNanos();
            while (System.nanoTime() < observationEnds) {
                assertEquals(ReplicaRole.FOLLOWER, cluster.server(0).view().role());
                assertEquals(0, cluster.server(0).view().currentTerm());
                LockSupport.parkNanos(Duration.ofMillis(20).toNanos());
            }
        }
    }

    @Test
    void higherTermVoteMakesLeaderStepDownAndElectionCanContinue(@TempDir Path temporary) {
        try (ClusterHarness cluster = new ClusterHarness(temporary, 3, TIMING)) {
            cluster.startAll();
            cluster.await(() -> converged(cluster, 3), WAIT);
            int oldLeader = cluster.leaderIndex();
            int voter = (oldLeader + 1) % 3;
            long higherTerm = cluster.server(oldLeader).view().currentTerm() + 5;
            Vote vote = new Vote(higherTerm, cluster.id(voter), 0, 0, VotePhase.ELECTION);
            PeerMessage message =
                    new PeerMessage(
                            MessageType.VOTE,
                            10_000,
                            ClusterHarness.CLUSTER,
                            ClusterHarness.GROUP,
                            cluster.id(voter),
                            RaftPeerCodec.encode(vote));
            try (Aeron aeron =
                            Aeron.connect(
                                    new Aeron.Context()
                                            .aeronDirectoryName(cluster.aeronDirectory()));
                    Publication publication =
                            aeron.addPublication(channel(cluster.endpoint(oldLeader)), 2001)) {
                UnsafeBuffer bytes = new UnsafeBuffer(PeerProtocolCodec.encode(message));
                cluster.await(() -> publication.offer(bytes) > 0, Duration.ofSeconds(3));
                cluster.await(
                        () ->
                                cluster.server(oldLeader).view().currentTerm() >= higherTerm
                                        && cluster.server(oldLeader).view().role()
                                                == ReplicaRole.FOLLOWER,
                        Duration.ofSeconds(3));
            }
            cluster.await(() -> converged(cluster, 3), WAIT);
            assertTrue(cluster.server(oldLeader).view().currentTerm() >= higherTerm);
        }
    }

    @Test
    void higherTermResponseMakesLeaderStepDown(@TempDir Path temporary) {
        try (ClusterHarness cluster = new ClusterHarness(temporary, 3, TIMING)) {
            cluster.startAll();
            cluster.await(() -> converged(cluster, 3), WAIT);
            int leader = cluster.leaderIndex();
            int follower = (leader + 1) % 3;
            long higherTerm = cluster.server(leader).view().currentTerm() + 7;
            PeerMessage response =
                    new PeerMessage(
                            MessageType.REPLICATION_RESULT,
                            30_000,
                            ClusterHarness.CLUSTER,
                            ClusterHarness.GROUP,
                            cluster.id(follower),
                            RaftPeerCodec.encode(new ReplicationResult(higherTerm, false)));
            try (Aeron aeron =
                            Aeron.connect(
                                    new Aeron.Context()
                                            .aeronDirectoryName(cluster.aeronDirectory()));
                    Publication publication =
                            aeron.addPublication(channel(cluster.endpoint(leader)), 2001)) {
                UnsafeBuffer bytes = new UnsafeBuffer(PeerProtocolCodec.encode(response));
                cluster.await(() -> publication.offer(bytes) > 0, Duration.ofSeconds(3));
                cluster.await(
                        () ->
                                cluster.server(leader).view().currentTerm() >= higherTerm
                                        && cluster.server(leader).view().role()
                                                == ReplicaRole.FOLLOWER,
                        Duration.ofSeconds(3));
            }
            cluster.await(() -> converged(cluster, 3), WAIT);
        }
    }

    @Test
    void staleHeartbeatDoesNotRefreshElectionDeadline(@TempDir Path temporary) {
        try (ClusterHarness cluster = new ClusterHarness(temporary, 3, TIMING)) {
            cluster.start(0);
            PeerMessage futureVote =
                    new PeerMessage(
                            MessageType.VOTE,
                            31_000,
                            ClusterHarness.CLUSTER,
                            ClusterHarness.GROUP,
                            cluster.id(1),
                            RaftPeerCodec.encode(
                                    new Vote(10, cluster.id(1), 0, 0, VotePhase.ELECTION)));
            PeerMessage staleHeartbeat =
                    new PeerMessage(
                            MessageType.REPLICATION,
                            31_001,
                            ClusterHarness.CLUSTER,
                            ClusterHarness.GROUP,
                            cluster.id(2),
                            RaftPeerCodec.encode(
                                    new Replication(9, cluster.id(2), 0, 0, 0, new byte[0])));
            try (Aeron aeron =
                            Aeron.connect(
                                    new Aeron.Context()
                                            .aeronDirectoryName(cluster.aeronDirectory()));
                    Publication publication =
                            aeron.addPublication(channel(cluster.endpoint(0)), 2001)) {
                UnsafeBuffer voteBytes = new UnsafeBuffer(PeerProtocolCodec.encode(futureVote));
                cluster.await(() -> publication.offer(voteBytes) > 0, Duration.ofSeconds(3));
                cluster.await(
                        () -> cluster.server(0).view().currentTerm() == 10, Duration.ofSeconds(3));
                long initialRound = cluster.server(0).view().electionRound();
                UnsafeBuffer heartbeatBytes =
                        new UnsafeBuffer(PeerProtocolCodec.encode(staleHeartbeat));
                long trafficEnds = System.nanoTime() + Duration.ofMillis(1300).toNanos();
                while (System.nanoTime() < trafficEnds) {
                    publication.offer(heartbeatBytes);
                    LockSupport.parkNanos(Duration.ofMillis(70).toNanos());
                }
                assertTrue(cluster.server(0).view().electionRound() > initialRound);
                assertEquals(10, cluster.server(0).view().currentTerm());
                assertEquals(null, cluster.server(0).view().leaderId());
            }
        }
    }

    @Test
    void fiveVotersKeepQuorumWithThreeAndCannotElectWithTwo(@TempDir Path temporary) {
        try (ClusterHarness cluster = new ClusterHarness(temporary, 5, TIMING)) {
            cluster.startAll();
            assertFalse(Quorum.reached(cluster.server(0).config().membership(),
                    java.util.Set.of(cluster.id(0), cluster.id(1))));
            assertTrue(Quorum.reached(cluster.server(0).config().membership(),
                    java.util.Set.of(cluster.id(0), cluster.id(1), cluster.id(2))));
            cluster.await(() -> converged(cluster, 5), WAIT);
            int leader = cluster.leaderIndex();
            List<Integer> followers = new ArrayList<>();
            for (int index = 0; index < cluster.size(); index++) {
                if (index != leader) {
                    followers.add(index);
                }
            }
            cluster.stop(followers.get(0));
            cluster.stop(followers.get(1));
            cluster.await(
                    () -> converged(cluster, 3) && cluster.leaderIndex() == leader,
                    Duration.ofSeconds(4));
            long stableTerm = cluster.server(leader).view().currentTerm();
            long stableEnds = System.nanoTime() + Duration.ofMillis(700).toNanos();
            while (System.nanoTime() < stableEnds) {
                assertEquals(leader, cluster.leaderIndex(), () -> cluster.activeViews().toString());
                assertEquals(stableTerm, cluster.server(leader).view().currentTerm());
                LockSupport.parkNanos(Duration.ofMillis(20).toNanos());
            }
            cluster.stop(leader);
            cluster.await(
                    () ->
                            cluster.activeViews().stream()
                                    .allMatch(view -> view.electionRound() >= 1),
                    Duration.ofSeconds(4));
            long noQuorumEnds = System.nanoTime() + Duration.ofMillis(900).toNanos();
            while (System.nanoTime() < noQuorumEnds) {
                assertEquals(-1, cluster.leaderIndex(), cluster.activeViews().toString());
                LockSupport.parkNanos(Duration.ofMillis(20).toNanos());
            }
        }
    }

    @Test
    void nearSimultaneousTimeoutsEventuallyConverge(@TempDir Path temporary) {
        ElectionConfig competing =
                new ElectionConfig(
                        Duration.ofMillis(120), Duration.ofMillis(190), Duration.ofMillis(35));
        try (ClusterHarness cluster = new ClusterHarness(temporary, 3, competing)) {
            cluster.startAll();
            cluster.await(() -> converged(cluster, 3), WAIT);
            assertTrue(cluster.activeViews().stream().anyMatch(view -> view.electionRound() >= 1));
            int leader = cluster.leaderIndex();
            long term = cluster.server(leader).view().currentTerm();
            long stableEnds = System.nanoTime() + Duration.ofMillis(400).toNanos();
            while (System.nanoTime() < stableEnds) {
                assertEquals(leader, cluster.leaderIndex(), () -> cluster.activeViews().toString());
                assertEquals(
                        term,
                        cluster.server(leader).view().currentTerm(),
                        () -> cluster.activeViews().toString());
                LockSupport.parkNanos(Duration.ofMillis(10).toNanos());
            }
        }
    }

    @Test
    void persistedTwoToTwoSplitVoteRecoversInANewTerm(@TempDir Path temporary) {
        ElectionConfig competing =
                new ElectionConfig(
                        Duration.ofSeconds(3), Duration.ofSeconds(4), Duration.ofMillis(100));
        try (ClusterHarness cluster = new ClusterHarness(temporary, 4, competing)) {
            cluster.startAll();
            try (Aeron aeron =
                    Aeron.connect(
                            new Aeron.Context().aeronDirectoryName(cluster.aeronDirectory()))) {
                for (int target = 0; target < 4; target++) {
                    int candidate = target % 2;
                    int targetIndex = target;
                    int candidateIndex = candidate;
                    Vote vote = new Vote(100, cluster.id(candidate), 0, 0, VotePhase.ELECTION);
                    PeerMessage message =
                            new PeerMessage(
                                    MessageType.VOTE,
                                    20_000 + target,
                                    ClusterHarness.CLUSTER,
                                    ClusterHarness.GROUP,
                                    cluster.id(candidate),
                                    RaftPeerCodec.encode(vote));
                    try (Publication publication =
                            aeron.addPublication(channel(cluster.endpoint(target)), 2001)) {
                        UnsafeBuffer bytes = new UnsafeBuffer(PeerProtocolCodec.encode(message));
                        cluster.await(() -> publication.offer(bytes) > 0, Duration.ofSeconds(3));
                        cluster.await(
                                () ->
                                        cluster.server(targetIndex).view().currentTerm() == 100
                                                && cluster.id(candidateIndex)
                                                        .equals(
                                                                cluster.server(targetIndex)
                                                                        .view()
                                                                        .votedFor()),
                                Duration.ofSeconds(2));
                    }
                }
            }
            cluster.await(
                    () ->
                            cluster.activeViews().size() == 4
                                    && cluster.activeViews().stream()
                                            .allMatch(
                                                    view ->
                                                            view.currentTerm() == 100
                                                                    && view.votedFor() != null),
                    Duration.ofSeconds(3));
            assertEquals(
                    2,
                    cluster.activeViews().stream()
                            .filter(view -> cluster.id(0).equals(view.votedFor()))
                            .count());
            assertEquals(
                    2,
                    cluster.activeViews().stream()
                            .filter(view -> cluster.id(1).equals(view.votedFor()))
                            .count());
            assertEquals(-1, cluster.leaderIndex());

            cluster.await(
                    () ->
                            converged(cluster, 4)
                                    && cluster.server(cluster.leaderIndex()).view().currentTerm()
                                            > 100,
                    Duration.ofSeconds(15));
        }
    }

    @Test
    void shutdownReleasesServerOwnedThreads(@TempDir Path temporary) {
        ClusterHarness cluster = new ClusterHarness(temporary, 3, TIMING);
        try {
            cluster.startAll();
            cluster.await(() -> converged(cluster, 3), WAIT);
        } finally {
            cluster.close();
        }
        long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (System.nanoTime() < deadline && hasServerThreads()) {
            LockSupport.parkNanos(Duration.ofMillis(10).toNanos());
        }
        assertFalse(hasServerThreads());
    }

    private static boolean hasServerThreads() {
        return Thread.getAllStackTraces().keySet().stream()
                .anyMatch(
                        thread ->
                                thread.isAlive() && thread.getName().startsWith("hyperraft-node-"));
    }

    private static String channel(io.hyperraft.core.endpoint.Endpoint endpoint) {
        return "aeron:udp?endpoint=" + endpoint.host() + ":" + endpoint.port();
    }

    private static boolean converged(ClusterHarness cluster, int expectedActive) {
        List<ReplicaView> views = cluster.activeViews();
        if (views.size() != expectedActive || cluster.leaderIndex() < 0) {
            return false;
        }
        ReplicaView leader = cluster.server(cluster.leaderIndex()).view();
        long leaders = views.stream().filter(view -> view.role() == ReplicaRole.LEADER).count();
        if (leaders != 1) {
            return false;
        }
        return views.stream()
                .allMatch(
                        view ->
                                view.currentTerm() == leader.currentTerm()
                                        && leader.nodeId().equals(view.leaderId())
                                        && (view.nodeId().equals(leader.nodeId())
                                                || view.role() == ReplicaRole.FOLLOWER));
    }
}

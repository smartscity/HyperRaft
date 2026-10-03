package io.hyperraft.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import io.hyperraft.consensus.election.Vote;
import io.hyperraft.consensus.election.VotePhase;
import io.hyperraft.consensus.election.VoteResult;
import io.hyperraft.consensus.leadership.ReplicaRole;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.runtime.config.ElectionConfig;
import io.hyperraft.runtime.peer.RaftPeerCodec;
import io.hyperraft.transport.aeron.config.AeronTransportConfig;
import io.hyperraft.transport.aeron.peer.AeronPeerTransport;
import io.hyperraft.transport.peer.MessageType;
import io.hyperraft.transport.peer.PeerAdmission;
import io.hyperraft.transport.peer.PeerMessage;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

class ElectionSafetyIntegrationTest {
    @Test
    void duplicateStaleAndNonMemberMessagesCannotCreateQuorum(@TempDir Path temporary)
            throws Exception {
        ElectionConfig timing =
                new ElectionConfig(
                        Duration.ofMillis(350), Duration.ofMillis(650), Duration.ofMillis(80));
        try (ClusterHarness cluster = new ClusterHarness(temporary, 5, timing)) {
            cluster.start(0);
            ThreadPoolExecutor resources =
                    new ThreadPoolExecutor(
                            1, 1, 0, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(4));
            BlockingQueue<PeerMessage> received = new ArrayBlockingQueue<>(16);
            AeronTransportConfig config =
                    new AeronTransportConfig(cluster.aeronDirectory(), 2001, 64, 3000, false);
            try (AeronPeerTransport peer =
                    new AeronPeerTransport(cluster.bindEndpoint(1), config)) {
                peer.start(
                        message -> {
                            received.add(message);
                            return PeerAdmission.ACCEPTED;
                        },
                        resources);
                PeerMessage first = received.poll(5, TimeUnit.SECONDS);
                assertNotNull(first);
                assertEquals(VotePhase.PRE_VOTE, RaftPeerCodec.vote(first.payload()).phase());
                PeerMessage grant =
                        new PeerMessage(
                                MessageType.VOTE_RESULT,
                                first.requestId(),
                                ClusterHarness.CLUSTER,
                                ClusterHarness.GROUP,
                                cluster.id(1),
                                RaftPeerCodec.encode(new VoteResult(0, true)));
                peer.send(cluster.endpoint(0), grant)
                        .toCompletableFuture()
                        .get(5, TimeUnit.SECONDS);
                peer.send(cluster.endpoint(0), grant)
                        .toCompletableFuture()
                        .get(5, TimeUnit.SECONDS);
                cluster.await(
                        () -> cluster.server(0).view().electionRound() >= 2, Duration.ofSeconds(4));
                peer.send(cluster.endpoint(0), grant)
                        .toCompletableFuture()
                        .get(5, TimeUnit.SECONDS);

                NodeId outsider = new NodeId("outsider");
                PeerMessage nonMember =
                        new PeerMessage(
                                MessageType.VOTE,
                                900,
                                ClusterHarness.CLUSTER,
                                ClusterHarness.GROUP,
                                outsider,
                                RaftPeerCodec.encode(
                                        new Vote(100, outsider, 0, 0, VotePhase.ELECTION)));
                peer.send(cluster.endpoint(0), nonMember)
                        .toCompletableFuture()
                        .get(5, TimeUnit.SECONDS);
                cluster.await(
                        () -> cluster.server(0).view().electionRound() >= 3, Duration.ofSeconds(4));
                assertEquals(0, cluster.server(0).view().currentTerm());
                assertEquals(ReplicaRole.FOLLOWER, cluster.server(0).view().role());
            } finally {
                resources.shutdown();
                resources.awaitTermination(5, TimeUnit.SECONDS);
            }
        }
    }
}

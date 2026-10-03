package io.hyperraft.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.hyperraft.consensus.election.Vote;
import io.hyperraft.consensus.election.VotePhase;
import io.hyperraft.consensus.election.VoteResult;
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
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

class PeerTransportIntegrationTest {
    @Test
    void backpressuredFragmentedMessageIsRetriedWithoutStoppingTransport(@TempDir Path temporary)
            throws Exception {
        ElectionConfig timing =
                new ElectionConfig(
                        Duration.ofMillis(300), Duration.ofMillis(600), Duration.ofMillis(100));
        try (ClusterHarness cluster = new ClusterHarness(temporary, 2, timing);
                var resources = java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var config = new AeronTransportConfig(cluster.aeronDirectory(), 2001, 64, 3000, false);
            var rejected = new java.util.concurrent.CountDownLatch(1);
            var accept = new java.util.concurrent.atomic.AtomicBoolean();
            BlockingQueue<PeerMessage> received = new ArrayBlockingQueue<>(2);
            try (var sender = new AeronPeerTransport(cluster.bindEndpoint(0), config);
                    var receiver = new AeronPeerTransport(cluster.bindEndpoint(1), config)) {
                sender.start(ignored -> PeerAdmission.ACCEPTED, resources);
                receiver.start(
                        message -> {
                            if (!accept.get()) {
                                rejected.countDown();
                                return PeerAdmission.BACKPRESSURED;
                            }
                            received.add(message);
                            return PeerAdmission.ACCEPTED;
                        },
                        resources);
                byte[] payload = new byte[32 * 1024];
                java.util.Arrays.fill(payload, (byte) 7);
                sender.send(
                                cluster.endpoint(1),
                                new PeerMessage(
                                        MessageType.REPLICATION,
                                        91,
                                        ClusterHarness.CLUSTER,
                                        ClusterHarness.GROUP,
                                        cluster.id(0),
                                        payload))
                        .toCompletableFuture()
                        .get(5, TimeUnit.SECONDS);
                assertTrue(rejected.await(5, TimeUnit.SECONDS));
                assertTrue(received.isEmpty());
                accept.set(true);
                PeerMessage delivered = received.poll(5, TimeUnit.SECONDS);
                assertNotNull(delivered);
                assertEquals(91, delivered.requestId());
                org.junit.jupiter.api.Assertions.assertArrayEquals(payload, delivered.payload());
                assertTrue(received.isEmpty());
            }
        }
    }

    @Test
    void realAeronCarriesVoteAndCorrelatedVoteResult(@TempDir Path temporary) throws Exception {
        ElectionConfig timing =
                new ElectionConfig(
                        Duration.ofMillis(300), Duration.ofMillis(600), Duration.ofMillis(100));
        try (ClusterHarness cluster = new ClusterHarness(temporary, 2, timing)) {
            AeronTransportConfig config =
                    new AeronTransportConfig(cluster.aeronDirectory(), 2001, 64, 3000, false);
            ThreadPoolExecutor resources =
                    new ThreadPoolExecutor(
                            2, 2, 0, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(4));
            BlockingQueue<PeerMessage> aReceived = new ArrayBlockingQueue<>(8);
            BlockingQueue<PeerMessage> bReceived = new ArrayBlockingQueue<>(8);
            try (AeronPeerTransport a = new AeronPeerTransport(cluster.bindEndpoint(0), config);
                    AeronPeerTransport b =
                            new AeronPeerTransport(cluster.bindEndpoint(1), config)) {
                a.start(
                        message -> {
                            aReceived.add(message);
                            return PeerAdmission.ACCEPTED;
                        },
                        resources);
                b.start(
                        message -> {
                            bReceived.add(message);
                            return PeerAdmission.ACCEPTED;
                        },
                        resources);
                Vote vote = new Vote(7, cluster.id(0), 0, 0, VotePhase.PRE_VOTE);
                a.send(
                                cluster.endpoint(1),
                                new PeerMessage(
                                        MessageType.VOTE,
                                        47,
                                        ClusterHarness.CLUSTER,
                                        ClusterHarness.GROUP,
                                        cluster.id(0),
                                        RaftPeerCodec.encode(vote)))
                        .toCompletableFuture()
                        .get(5, TimeUnit.SECONDS);
                PeerMessage request = bReceived.poll(5, TimeUnit.SECONDS);
                assertNotNull(request);
                assertEquals(47, request.requestId());
                assertEquals(cluster.id(0), request.sourceNodeId());
                assertEquals(vote, RaftPeerCodec.vote(request.payload()));

                VoteResult result = new VoteResult(6, true);
                b.send(
                                cluster.endpoint(0),
                                new PeerMessage(
                                        MessageType.VOTE_RESULT,
                                        request.requestId(),
                                        ClusterHarness.CLUSTER,
                                        ClusterHarness.GROUP,
                                        cluster.id(1),
                                        RaftPeerCodec.encode(result)))
                        .toCompletableFuture()
                        .get(5, TimeUnit.SECONDS);
                PeerMessage response = aReceived.poll(5, TimeUnit.SECONDS);
                assertNotNull(response);
                assertEquals(47, response.requestId());
                assertEquals(cluster.id(1), response.sourceNodeId());
                assertEquals(result, RaftPeerCodec.voteResult(response.payload()));
            } finally {
                resources.shutdown();
                assertTrue(resources.awaitTermination(5, TimeUnit.SECONDS));
            }
        }
    }

    @Test
    void persistedVotePreventsSecondGrantInSameTerm(@TempDir Path temporary) throws Exception {
        ElectionConfig timing =
                new ElectionConfig(
                        Duration.ofMillis(500), Duration.ofMillis(900), Duration.ofMillis(100));
        try (ClusterHarness cluster = new ClusterHarness(temporary, 3, timing)) {
            cluster.start(0);
            AeronTransportConfig config =
                    new AeronTransportConfig(cluster.aeronDirectory(), 2001, 64, 3000, false);
            ThreadPoolExecutor resources =
                    new ThreadPoolExecutor(
                            2, 2, 0, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(4));
            BlockingQueue<PeerMessage> bReceived = new ArrayBlockingQueue<>(8);
            BlockingQueue<PeerMessage> cReceived = new ArrayBlockingQueue<>(8);
            try (AeronPeerTransport b = new AeronPeerTransport(cluster.bindEndpoint(1), config);
                    AeronPeerTransport c =
                            new AeronPeerTransport(cluster.bindEndpoint(2), config)) {
                b.start(
                        message -> {
                            bReceived.add(message);
                            return PeerAdmission.ACCEPTED;
                        },
                        resources);
                c.start(
                        message -> {
                            cReceived.add(message);
                            return PeerAdmission.ACCEPTED;
                        },
                        resources);
                VoteResult first = requestVote(cluster, b, 1, 10, 101, bReceived);
                assertTrue(first.granted());
                assertEquals(10, first.term());
                cluster.await(
                        () -> cluster.id(1).equals(cluster.server(0).view().votedFor()),
                        Duration.ofSeconds(2));

                cluster.stop(0);
                cluster.start(0);
                assertEquals(10, cluster.server(0).view().currentTerm());
                assertEquals(cluster.id(1), cluster.server(0).view().votedFor());
                VoteResult second = requestVote(cluster, c, 2, 10, 102, cReceived);
                assertFalse(second.granted());
                assertEquals(10, second.term());
                assertEquals(cluster.id(1), cluster.server(0).view().votedFor());

                VoteResult higher = requestVote(cluster, c, 2, 11, 103, cReceived);
                assertTrue(higher.granted());
                assertEquals(11, higher.term());
                assertEquals(cluster.id(2), cluster.server(0).view().votedFor());
            } finally {
                resources.shutdown();
                assertTrue(resources.awaitTermination(5, TimeUnit.SECONDS));
            }
        }
    }

    private static VoteResult requestVote(
            ClusterHarness cluster,
            AeronPeerTransport sender,
            int senderIndex,
            long term,
            long requestId,
            BlockingQueue<PeerMessage> responses)
            throws Exception {
        Vote vote = new Vote(term, cluster.id(senderIndex), 0, 0, VotePhase.ELECTION);
        sender.send(
                        cluster.endpoint(0),
                        new PeerMessage(
                                MessageType.VOTE,
                                requestId,
                                ClusterHarness.CLUSTER,
                                ClusterHarness.GROUP,
                                cluster.id(senderIndex),
                                RaftPeerCodec.encode(vote)))
                .toCompletableFuture()
                .get(5, TimeUnit.SECONDS);
        PeerMessage response = responses.poll(5, TimeUnit.SECONDS);
        assertNotNull(response);
        assertEquals(requestId, response.requestId());
        return RaftPeerCodec.voteResult(response.payload());
    }

    @Test
    void boundedAeronOutboundRejectsOverflowAndCloseFailsPending(@TempDir Path temporary)
            throws Exception {
        ElectionConfig timing =
                new ElectionConfig(
                        Duration.ofMillis(300), Duration.ofMillis(600), Duration.ofMillis(100));
        try (ClusterHarness cluster = new ClusterHarness(temporary, 2, timing)) {
            AeronTransportConfig config =
                    new AeronTransportConfig(cluster.aeronDirectory(), 2001, 1, 10_000, false);
            ThreadPoolExecutor resources =
                    new ThreadPoolExecutor(
                            1, 1, 0, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(4));
            AeronPeerTransport peer = new AeronPeerTransport(cluster.bindEndpoint(0), config);
            try {
                peer.start(ignored -> PeerAdmission.ACCEPTED, resources);
                PeerMessage message =
                        new PeerMessage(
                                MessageType.VOTE,
                                1,
                                ClusterHarness.CLUSTER,
                                ClusterHarness.GROUP,
                                cluster.id(0),
                                RaftPeerCodec.encode(
                                        new Vote(1, cluster.id(0), 0, 0, VotePhase.PRE_VOTE)));
                var first = peer.send(cluster.endpoint(1), message).toCompletableFuture();
                var overflow = peer.send(cluster.endpoint(1), message).toCompletableFuture();
                assertThrows(ExecutionException.class, () -> overflow.get(2, TimeUnit.SECONDS));
                peer.close();
                assertThrows(ExecutionException.class, () -> first.get(2, TimeUnit.SECONDS));
            } finally {
                peer.close();
                resources.shutdown();
                assertTrue(resources.awaitTermination(5, TimeUnit.SECONDS));
            }
        }
    }
}

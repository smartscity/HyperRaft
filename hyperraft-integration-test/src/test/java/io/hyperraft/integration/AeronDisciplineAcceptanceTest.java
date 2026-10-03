package io.hyperraft.integration;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import io.aeron.Aeron;
import io.aeron.Publication;
import io.hyperraft.consensus.election.Vote;
import io.hyperraft.consensus.election.VotePhase;
import io.hyperraft.runtime.config.ElectionConfig;
import io.hyperraft.runtime.peer.RaftPeerCodec;
import io.hyperraft.transport.aeron.config.AeronTransportConfig;
import io.hyperraft.transport.aeron.peer.AeronPeerTransport;
import io.hyperraft.transport.peer.MessageType;
import io.hyperraft.transport.peer.PeerMessage;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.locks.LockSupport;
import org.agrona.concurrent.UnsafeBuffer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Exercises HyperRaft's failed-send contract over an actual Aeron MediaDriver. */
final class AeronDisciplineAcceptanceTest {
    @Test
    void malformedFrameIsRejectedAndSubsequentPublicationRetainsOrder(
            @TempDir Path temporary) throws Exception {
        ElectionConfig timing = new ElectionConfig(Duration.ofMillis(300),
                Duration.ofMillis(600), Duration.ofMillis(70));
        try (ClusterHarness cluster = new ClusterHarness(temporary, 2, timing)) {
            AeronTransportConfig config = new AeronTransportConfig(
                    cluster.aeronDirectory(), 2001, 16, 3000, false);
            ThreadPoolExecutor resources = new ThreadPoolExecutor(1, 1, 0,
                    TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(4));
            BlockingQueue<PeerMessage> received = new ArrayBlockingQueue<>(16);
            try (AeronPeerTransport receiver = new AeronPeerTransport(
                    cluster.bindEndpoint(0), config)) {
                receiver.start(received::add, resources);
                try (Aeron aeron = Aeron.connect(new Aeron.Context()
                        .aeronDirectoryName(cluster.aeronDirectory()));
                     Publication publication = aeron.addPublication(
                             "aeron:udp?endpoint=" + cluster.endpoint(0).host() + ":"
                                     + cluster.endpoint(0).port(), 2001)) {
                    offerWithin(publication, new byte[] {1, 2, 3});
                    for (int request = 1; request <= 10; request++) {
                        PeerMessage message = new PeerMessage(MessageType.VOTE, request,
                                ClusterHarness.CLUSTER, ClusterHarness.GROUP, cluster.id(1),
                                RaftPeerCodec.encode(new Vote(1, cluster.id(1), 0, 0,
                                        VotePhase.PRE_VOTE)));
                        offerWithin(publication,
                                io.hyperraft.transport.peer.PeerProtocolCodec.encode(message));
                    }
                    for (int request = 1; request <= 10; request++) {
                        PeerMessage message = received.poll(3, TimeUnit.SECONDS);
                        assertNotNull(message);
                        assertEquals(request, message.requestId());
                    }
                    assertTrue(received.isEmpty());
                }
            } finally {
                resources.shutdown();
                assertTrue(resources.awaitTermination(5, TimeUnit.SECONDS));
            }
        }
    }

    private static void offerWithin(Publication publication, byte[] bytes) {
        UnsafeBuffer buffer = new UnsafeBuffer(bytes);
        long deadline = System.nanoTime() + Duration.ofSeconds(3).toNanos();
        while (System.nanoTime() < deadline) {
            if (publication.offer(buffer) > 0) {
                return;
            }
            LockSupport.parkNanos(Duration.ofMillis(1).toNanos());
        }
        throw new AssertionError("Aeron publication did not accept test frame");
    }

    @Test
    void noSubscriber_sendFailsExplicitlyAndReturnsOutboundCredit(@TempDir Path temporary)
            throws Exception {
        ElectionConfig timing = new ElectionConfig(Duration.ofMillis(300),
                Duration.ofMillis(600), Duration.ofMillis(70));
        try (ClusterHarness cluster = new ClusterHarness(temporary, 2, timing)) {
            AeronTransportConfig config = new AeronTransportConfig(
                    cluster.aeronDirectory(), 2001, 1, 350, false);
            ThreadPoolExecutor resources = new ThreadPoolExecutor(1, 1, 0,
                    TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(4));
            try (AeronPeerTransport sender = new AeronPeerTransport(
                    cluster.bindEndpoint(0), config)) {
                sender.start(ignored -> { }, resources);
                PeerMessage message = new PeerMessage(MessageType.VOTE, 1,
                        ClusterHarness.CLUSTER, ClusterHarness.GROUP, cluster.id(0),
                        RaftPeerCodec.encode(new Vote(1, cluster.id(0), 0, 0,
                                VotePhase.PRE_VOTE)));
                ExecutionException first = assertThrows(ExecutionException.class, () -> sender.send(
                        cluster.endpoint(1), message).toCompletableFuture()
                        .get(3, TimeUnit.SECONDS));
                assertInstanceOf(IllegalStateException.class, first.getCause());
                ExecutionException second = assertThrows(ExecutionException.class, () -> sender.send(
                        cluster.endpoint(1), message).toCompletableFuture()
                        .get(3, TimeUnit.SECONDS));
                assertInstanceOf(IllegalStateException.class, second.getCause());
            } finally {
                resources.shutdown();
                assertTrue(resources.awaitTermination(5, TimeUnit.SECONDS));
            }
        }
    }
}

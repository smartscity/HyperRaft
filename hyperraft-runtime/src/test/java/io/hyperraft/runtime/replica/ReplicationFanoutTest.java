package io.hyperraft.runtime.replica;

import static org.junit.jupiter.api.Assertions.*;

import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.core.log.LogEntryKind;
import io.hyperraft.core.membership.model.GroupMembership;
import io.hyperraft.core.membership.model.GroupMembershipConfig;
import io.hyperraft.core.protocol.Replication;
import io.hyperraft.runtime.failure.RuntimeFailure;
import io.hyperraft.runtime.membership.MembershipLog;
import io.hyperraft.runtime.peer.RaftPeerCodec;
import io.hyperraft.storage.log.FileLogStorage;
import io.hyperraft.transport.peer.MessageType;
import io.hyperraft.transport.peer.PeerInbound;
import io.hyperraft.transport.peer.PeerMessage;
import io.hyperraft.transport.peer.PeerTransport;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;

/**
 * Counts actual body encodings and observes the envelopes handed to the transport.
 */
@ResourceLock(Resources.SYSTEM_PROPERTIES)
final class ReplicationFanoutTest {
    private static final String OPTION = "hyperraft.experimental.peerFanout";
    private static final NodeId A = new NodeId("a");
    private static final NodeId B = new NodeId("b");
    private static final NodeId C = new NodeId("c");
    private static final GroupId GROUP = new GroupId("group");
    private static final Replication FIRST = batch(2, 1);
    private static final Replication NEXT = batch(3, 3);
    private final RecordingTransport transport = new RecordingTransport();
    private final ReplicaLifecycle lifecycle = new ReplicaLifecycle();
    private final List<Replication> encodings = new ArrayList<>();
    private ReplicaTopology topology;
    private MembershipLog membership;

    private static Replication batch(long index, long previousTerm) {
        return new Replication(3, A, index - 1, previousTerm, 1,
                List.of(new LogEntry(index, 3, new byte[] {(byte) index})));
    }

    @BeforeEach
    void start(@TempDir Path root) {
        var group = GroupMembership.bootstrap(GroupMembershipConfig.voters(Set.of(A, B, C)));
        topology = new ReplicaTopology(new ClusterId("cluster"), GROUP, A, group, Map.of(
                A, new Endpoint("localhost", 9101),
                B, new Endpoint("localhost", 9102),
                C, new Endpoint("localhost", 9103)));
        membership = new MembershipLog(new FileLogStorage(root, A, GROUP), group);
        lifecycle.start();
    }

    private ReplicaPeerChannel channel() {
        return new ReplicaPeerChannel(topology, transport, membership, lifecycle);
    }

    private ReplicationFanout countedSender() {
        return new ReplicationFanout(channel(), request -> {
            encodings.add(request);
            return RaftPeerCodec.encode(request);
        });
    }

    @Test
    void capabilityNeverDisplacesTheSingleDataCredit() {
        String key = "hyperraft.experimental.compactRun";
        String prior = System.setProperty(key, "true");
        try {
            var single = new SingleCredit();
            var channel = new ReplicaPeerChannel(topology, single, membership, lifecycle);
            for (int i = 0; i < 3; i++) {
                assertTrue(channel.replicate(B, 42, FIRST).toCompletableFuture().isDone());
                assertEquals(42, single.accepted.requestId());
                assertEquals(FIRST, RaftPeerCodec.replication(single.accepted.payload()));
                assertEquals(i + 1, single.refused);
                channel.onRetry(B);
                single.accepted = null;
            }
        } finally {
            if (prior == null) {
                System.clearProperty(key);
            } else {
                System.setProperty(key, prior);
            }
        }
    }

    private static final class SingleCredit implements PeerTransport,
            io.hyperraft.transport.peer.internal.ReplicationNegotiation {
        private PeerMessage accepted;
        private int refused;

        @Override
        public void start(PeerInbound inbound, Executor executor) {}

        @Override
        public CompletionStage<Void> send(Endpoint target, PeerMessage message) {
            if (accepted != null) {
                refused++;
                assertEquals(0, message.requestId());
                return CompletableFuture.failedFuture(new RejectedExecutionException());
            }
            accepted = message;
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public void close() {}
    }

    @Test
    void startupSelectionIsFixedAndOnlyMultipleOffersAcquireAFreshSender() {
        var first = new AppendReplicationPlan.Offer(B, FIRST);
        var second = new AppendReplicationPlan.Offer(C, FIRST);
        var plan = new AppendReplicationPlan(3, List.of(first, second));
        String previous = System.clearProperty(OPTION);
        try {
            var direct = channel();
            System.setProperty(OPTION, "true");
            assertSame(direct, direct.forPlan(plan));
            var enabled = channel();
            System.clearProperty(OPTION);
            assertSame(enabled, enabled.forPlan(new AppendReplicationPlan(3, List.of())));
            assertSame(enabled, enabled.forPlan(new AppendReplicationPlan(3, List.of(first))));
            var sender = enabled.forPlan(plan);
            assertInstanceOf(ReplicationFanout.class, sender);
            assertNotSame(sender, enabled.forPlan(plan));
            for (var offer : plan.offers()) {
                sender.replicate(offer.peer(), enabled.nextRequestId(), offer.request());
            }
            assertEquals(List.of(1L, 2L), transport.messages.stream().map(PeerMessage::requestId).toList());
            assertEquals(List.of(9102, 9103), transport.targets.stream().map(Endpoint::port).toList());
        } finally {
            restore(OPTION, previous);
        }
    }

    @Test
    void compactBodiesReachBothDirectAndSharedOffersWithIndependentEnvelopes() {
        String compact = "hyperraft.experimental.compactEncoding";
        String oldCompact = System.setProperty(compact, "true");
        String oldFanout = System.setProperty(OPTION, "true");
        ReplicaPeerChannel channel;
        try {
            channel = channel();
        } finally {
            restore(compact, oldCompact);
            restore(OPTION, oldFanout);
        }
        var plan = new AppendReplicationPlan(3, List.of(
                new AppendReplicationPlan.Offer(B, FIRST), new AppendReplicationPlan.Offer(C, FIRST)));
        var sender = assertInstanceOf(ReplicationFanout.class, channel.forPlan(plan));
        sender.replicate(B, 11, FIRST);
        sender.replicate(C, 12, FIRST);
        channel.replicate(B, 13, NEXT);
        transport.messages.getFirst().payload()[0] = 0;
        assertEquals(List.of(FIRST, FIRST, NEXT), transport.requests());
        assertEquals(List.of(11L, 12L, 13L), transport.messages.stream().map(PeerMessage::requestId).toList());
    }

    private static void restore(String key, String previous) {
        if (previous == null) {
            System.clearProperty(key);
        } else {
            System.setProperty(key, previous);
        }
    }

    @Test
    void twoBodiesCoverFourIndependentOffersIncludingEqualReconstructedEntries() {
        var sender = countedSender();
        var first = sender.replicate(B, 11, FIRST).toCompletableFuture();
        var next = sender.replicate(B, 12, NEXT).toCompletableFuture();
        var other = sender.replicate(C, 13, batch(2, 1)).toCompletableFuture();
        var last = sender.replicate(C, 14, batch(3, 3)).toCompletableFuture();
        assertEquals(List.of(FIRST, NEXT), encodings);
        assertEquals(List.of(11L, 12L, 13L, 14L), transport.messages.stream().map(PeerMessage::requestId).toList());
        assertEquals(List.of(FIRST, NEXT, FIRST, NEXT), transport.requests());
        transport.offers.get(3).complete(null);
        assertTrue(last.isDone());
        assertFalse(other.isDone());
        assertFalse(first.isDone());
        assertFalse(next.isDone());
        transport.offers.getFirst().completeExceptionally(new RejectedExecutionException("full"));
        assertTrue(first.isCompletedExceptionally());
        assertFalse(other.isDone());
        transport.offers.get(2).complete(null);
        assertNull(other.join());
    }

    @Test
    void mismatchedContentAndHeadersCannotReuseAnEncodingOrEvictEitherSlot() {
        var sender = countedSender();
        var requests = List.of(FIRST, NEXT,
                new Replication(4, A, 1, 1, 1, FIRST.entries()),
                new Replication(3, B, 1, 1, 1, FIRST.entries()),
                new Replication(3, A, 1, 1, 0, FIRST.entries()),
                batch(2, 2),
                new Replication(3, A, 1, 1, 1, List.of(new LogEntry(2, 3, new byte[] {9}))),
                new Replication(3, A, 1, 1, 1,
                        List.of(new LogEntry(2, 3, LogEntryKind.CONFIGURATION, new byte[] {2}))));
        for (int i = 0; i < requests.size(); i++) {
            sender.replicate(B, i, requests.get(i));
        }
        assertEquals(requests, transport.requests());
        sender.replicate(C, 20, requests.getLast());
        sender.replicate(C, 21, FIRST);
        sender.replicate(C, 22, NEXT);
        assertEquals(requests.size() + 1, encodings.size());
        assertEquals(requests.getLast(), encodings.getLast());
    }

    @Test
    void failureDoesNotInstallABodyAndCacheHitStillChecksLifecycle() {
        var sender = countedSender();
        var oversized = new Replication(3, A, 2, 3, 1,
                List.of(new LogEntry(3, 3, new byte[32 * 1024 + 1])));
        sender.replicate(B, 1, FIRST);
        assertThrows(IllegalArgumentException.class, () -> sender.replicate(B, 2, oversized));
        assertThrows(IllegalArgumentException.class, () -> sender.replicate(C, 3, oversized));
        sender.replicate(B, 4, NEXT);
        sender.replicate(C, 5, NEXT);
        lifecycle.beginStop(null);
        var stopped = sender.replicate(C, 6, FIRST).toCompletableFuture();
        var error = assertThrows(CompletionException.class, stopped::join);
        assertEquals(RuntimeFailure.Reason.SERVER_STOPPED,
                assertInstanceOf(RuntimeFailure.class, error.getCause()).reason());
        assertEquals(List.of(FIRST, oversized, oversized, NEXT), encodings);
        assertEquals(List.of(FIRST, NEXT, NEXT), transport.requests());
    }

    private static final class RecordingTransport implements PeerTransport {
        private final List<Endpoint> targets = new ArrayList<>();
        private final List<PeerMessage> messages = new ArrayList<>();
        private final List<CompletableFuture<Void>> offers = new ArrayList<>();

        @Override
        public void start(PeerInbound inbound, Executor executor) {}

        @Override
        public CompletionStage<Void> send(Endpoint target, PeerMessage message) {
            assertEquals(MessageType.REPLICATION, message.type());
            targets.add(target);
            messages.add(message);
            var offer = new CompletableFuture<Void>();
            offers.add(offer);
            return offer;
        }

        List<Replication> requests() {
            return messages.stream().map(message -> RaftPeerCodec.replication(message.payload())).toList();
        }

        @Override
        public void close() {}
    }
}

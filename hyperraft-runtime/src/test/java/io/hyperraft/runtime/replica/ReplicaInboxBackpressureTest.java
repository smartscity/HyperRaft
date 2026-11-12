package io.hyperraft.runtime.replica;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.*;

import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.membership.model.GroupMembership;
import io.hyperraft.core.membership.model.GroupMembershipConfig;
import io.hyperraft.transport.peer.MessageType;
import io.hyperraft.transport.peer.PeerAdmission;
import io.hyperraft.transport.peer.PeerMessage;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/** Architecture gate: admitted peer work must never disappear on overload. */
final class ReplicaInboxBackpressureTest {
    @Test
    void acknowledgementPriorityNeverSkipsHeadTrafficOrDrainsTheBacklog() {
        var inbox = inbox();
        var cluster = new ClusterId("inbox");
        var group = new GroupId("group");
        var peer = new NodeId("peer");
        inbox.receive(new PeerMessage(MessageType.VOTE, 1, cluster, group, peer, new byte[0]));
        inbox.receive(new PeerMessage(MessageType.REPLICATION_RESULT, 2, cluster, group, peer, new byte[0]));
        inbox.receive(new PeerMessage(MessageType.REPLICATION_RESULT, 3, cluster, group, peer, new byte[0]));
        List<Long> handled = new ArrayList<>();
        java.util.function.Predicate<PeerMessage> eligible = message ->
                message.type() == MessageType.REPLICATION_RESULT;
        assertFalse(inbox.drainAcknowledgement(eligible, message -> handled.add(message.requestId())));
        assertTrue(handled.isEmpty());
        assertTrue(inbox.drain(message -> handled.add(message.requestId()), ignored -> {}));
        assertEquals(List.of(1L), handled);
        assertTrue(inbox.drainAcknowledgement(eligible, message -> handled.add(message.requestId())));
        assertEquals(List.of(1L, 2L), handled, "one priority opportunity cannot consume both ACKs");
        assertTrue(inbox.drainAcknowledgement(eligible, message -> handled.add(message.requestId())));
        assertEquals(List.of(1L, 2L, 3L), handled);
        inbox.stop(new IllegalStateException("test complete"));
    }

    @Test
    void aheadAdmissionCannotCrossVoteHigherTermOrConflictHead() {
        var cluster = new ClusterId("inbox");
        var group = new GroupId("group");
        var peer = new NodeId("peer");
        var barriers = List.of(
                new PeerMessage(MessageType.VOTE, 1, cluster, group, peer, new byte[0]),
                new PeerMessage(MessageType.REPLICATION_RESULT, 2, cluster, group, peer,
                        io.hyperraft.runtime.peer.RaftPeerCodec.encode(
                                new io.hyperraft.core.protocol.ReplicationResult(2, true, 1, 0))),
                new PeerMessage(MessageType.REPLICATION_RESULT, 3, cluster, group, peer,
                        io.hyperraft.runtime.peer.RaftPeerCodec.encode(
                                new io.hyperraft.core.protocol.ReplicationResult(1, false, 0, 1))));
        java.util.function.Predicate<PeerMessage> eligible = message -> {
            if (message.type() != MessageType.REPLICATION_RESULT) {
                return false;
            }
            var response = io.hyperraft.runtime.peer.RaftPeerCodec.replicationResult(message.payload());
            return response.term() == 1 && response.success();
        };
        for (var barrier : barriers) {
            var inbox = inbox();
            var append = inbox.append(new byte[1]);
            inbox.receive(barrier);
            inbox.receive(new PeerMessage(MessageType.REPLICATION_RESULT, 4, cluster, group, peer,
                    io.hyperraft.runtime.peer.RaftPeerCodec.encode(
                            new io.hyperraft.core.protocol.ReplicationResult(1, true, 1, 0))));
            assertFalse(inbox.drainAcknowledgement(eligible, ignored -> fail("skipped barrier")));
            assertFalse(inbox.drainAhead(ignored -> fail("append crossed barrier"),
                    new AppendCapacity(32, 49152)));
            assertFalse(append.isDone());
            assertTrue(inbox.drainBatch(message -> assertSame(barrier, message),
                    ignored -> fail("append crossed barrier"), ignored -> {}, ignored -> {}));
            assertTrue(inbox.drainAcknowledgement(eligible, message -> assertEquals(4, message.requestId())));
            assertTrue(inbox.drainAhead(batch -> batch.forEach(request -> request.result().complete(
                    new io.hyperraft.core.log.LogEntry(1, 1, request.payload()))),
                    new AppendCapacity(32, 49152)));
            assertTrue(append.isDone());
            inbox.stop(new IllegalStateException("test complete"));
        }
    }

    @Test
    void aheadAdmissionRetainsLocalControlPriority() {
        var inbox = inbox();
        var append = inbox.append(new byte[1]);
        var peer = new NodeId("peer");
        var change = inbox.change(ReplicaInbox.MembershipAction.ADD_LEARNER, peer);
        var transfer = inbox.transferLeadership(peer);
        assertFalse(inbox.drainAhead(ignored -> fail("crossed control"), new AppendCapacity(32, 49152)));
        assertTrue(inbox.drainBatch(ignored -> {}, ignored -> fail("crossed control"),
                request -> request.result().complete(null), ignored -> fail("change precedes transfer")));
        assertTrue(change.isDone());
        assertFalse(inbox.drainAhead(ignored -> fail("crossed transfer"), new AppendCapacity(32, 49152)));
        assertTrue(inbox.drainBatch(ignored -> {}, ignored -> fail("crossed transfer"),
                ignored -> fail("change already drained"), request -> request.result().complete(peer)));
        assertTrue(transfer.isDone());
        inbox.stop(new IllegalStateException("test complete"));
        assertTrue(append.isCompletedExceptionally());
    }

    @Test
    void blockedHandlerDoesNotBlockAdmissionAndStopRejectsOnlyQueuedOwnership() throws Exception {
        ReplicaInbox inbox = inbox();
        var accepted = inbox.append(new byte[] {1});
        var entered = new java.util.concurrent.CountDownLatch(1);
        var release = new java.util.concurrent.CountDownLatch(1);
        try (var owner = Executors.newSingleThreadExecutor(); var producer = Executors.newSingleThreadExecutor()) {
            var drain = owner.submit(() -> inbox.drainBatch(ignored -> {}, batch -> {
                assertFalse(Thread.holdsLock(inbox));
                entered.countDown();
                try {
                    assertTrue(release.await(5, TimeUnit.SECONDS));
                } catch (InterruptedException failure) {
                    throw new IllegalStateException(failure);
                }
                batch.forEach(request -> request.result().complete(
                        new io.hyperraft.core.log.LogEntry(1, 1, request.payload())));
            }, ignored -> {}, ignored -> {}));
            try {
                assertTrue(entered.await(2, TimeUnit.SECONDS));
                var queued = producer.submit(() -> inbox.append(new byte[] {2})).get(2, TimeUnit.SECONDS);
                inbox.stop(new IllegalStateException("stop queued work"));
                assertTrue(queued.isCompletedExceptionally());
                assertFalse(accepted.isDone(), "extracted work belongs to the dispatcher");
            } finally {
                release.countDown();
            }
            assertTrue(drain.get(2, TimeUnit.SECONDS));
            assertEquals(1, accepted.get(2, TimeUnit.SECONDS).payload()[0]);
            assertTrue(inbox.append(new byte[] {3}).isCompletedExceptionally());
        }
    }

    @Test
    void callbackFailureTerminatesEveryExtractedRequest() {
        ReplicaInbox inbox = inbox();
        var first = inbox.append(new byte[] {1});
        var second = inbox.append(new byte[] {2});
        var failure = new IllegalStateException("handler failed before next owner");
        assertSame(failure, assertThrows(IllegalStateException.class, () -> inbox.drainBatch(
                ignored -> {}, batch -> { throw failure; }, ignored -> {}, ignored -> {})));
        assertTrue(first.isCompletedExceptionally());
        assertTrue(second.isCompletedExceptionally());
        var change = inbox.change(ReplicaInbox.MembershipAction.ADD_LEARNER, new NodeId("peer"));
        assertThrows(IllegalStateException.class, () -> inbox.drainBatch(
                ignored -> {}, ignored -> {}, request -> { throw failure; }, ignored -> {}));
        assertTrue(change.isCompletedExceptionally());
        inbox.stop(failure);
    }

    private static ReplicaInbox inbox() {
        var local = new NodeId("local");
        var peer = new NodeId("peer");
        var membership = GroupMembership.bootstrap(GroupMembershipConfig.voters(Set.of(local, peer)));
        var inbox = new ReplicaInbox(new ReplicaTopology(new ClusterId("inbox"), new GroupId("group"),
                local, membership, Map.of(local, new Endpoint("localhost", 20101),
                        peer, new Endpoint("localhost", 20102))));
        inbox.start();
        return inbox;
    }

    @Test
    void peerIngressOnlyAdmitsAndProtocolHandlerRunsOnReplicaOwner() throws Exception {
        ClusterId clusterId = new ClusterId("owner-cluster");
        GroupId groupId = new GroupId("owner-group");
        NodeId local = new NodeId("local");
        NodeId peer = new NodeId("peer");
        GroupMembership membership = GroupMembership.bootstrap(GroupMembershipConfig.voters(Set.of(
                local,
                peer)));
        ReplicaTopology topology = new ReplicaTopology(clusterId, groupId, local,
                membership, Map.of(local, new Endpoint("127.0.0.1", 20111),
                        peer, new Endpoint("127.0.0.1", 20112)));
        ReplicaInbox inbox = new ReplicaInbox(topology, 2);
        inbox.start();
        PeerMessage message = new PeerMessage(MessageType.VOTE, 1,
                clusterId, groupId, peer, new byte[0]);
        AtomicLong handlerThread = new AtomicLong(-1);
        AtomicLong mutation = new AtomicLong();
        try (var ingress = Executors.newSingleThreadExecutor();
                var owner = Executors.newSingleThreadExecutor()) {
            long ingressThread = ingress.submit(() -> {
                assertEquals(PeerAdmission.ACCEPTED, inbox.receive(message));
                return Thread.currentThread().threadId();
            }).get(2, TimeUnit.SECONDS);
            assertEquals(0, mutation.get());
            long ownerThread = owner.submit(() -> {
                assertEquals(true, inbox.drain(received -> {
                    handlerThread.set(Thread.currentThread().threadId());
                    mutation.incrementAndGet();
                }, ignored -> {}));
                return Thread.currentThread().threadId();
            }).get(2, TimeUnit.SECONDS);
            assertNotEquals(ingressThread, ownerThread);
            assertEquals(ownerThread, handlerThread.get());
            assertEquals(1, mutation.get());
        } finally {
            inbox.stop(new IllegalStateException("test finished"));
        }
    }

    @Test
    void fullPeerInbox_reportsBackpressureInsteadOfSilentlyDroppingMessage() {
        ClusterId clusterId = new ClusterId("inbox-test");
        GroupId groupId = new GroupId("group");
        NodeId local = new NodeId("local");
        NodeId peer = new NodeId("peer");
        GroupMembership membership =
                GroupMembership.bootstrap(GroupMembershipConfig.voters(Set.of(
                                local,
                                peer)));
        ReplicaTopology topology =
                new ReplicaTopology(
                        clusterId,
                        groupId,
                        local,
                        membership,
                        Map.of(
                                local,
                                new Endpoint("127.0.0.1", 20101),
                                peer,
                                new Endpoint("127.0.0.1", 20102)));
        ReplicaInbox inbox = new ReplicaInbox(topology, 2);
        inbox.start();
        PeerMessage first =
                new PeerMessage(MessageType.VOTE, 1, clusterId, groupId, peer, new byte[0]);
        PeerMessage second =
                new PeerMessage(MessageType.VOTE, 2, clusterId, groupId, peer, new byte[0]);
        PeerMessage third =
                new PeerMessage(MessageType.VOTE, 3, clusterId, groupId, peer, new byte[0]);
        assertEquals(PeerAdmission.ACCEPTED, inbox.receive(first));
        assertEquals(PeerAdmission.ACCEPTED, inbox.receive(second));
        assertEquals(PeerAdmission.BACKPRESSURED, inbox.receive(third));

        List<Long> processed = new ArrayList<>();
        inbox.drain(message -> processed.add(message.requestId()), ignored -> {});
        assertEquals(PeerAdmission.ACCEPTED, inbox.receive(third));
        inbox.drain(message -> processed.add(message.requestId()), ignored -> {});
        inbox.drain(message -> processed.add(message.requestId()), ignored -> {});
        assertEquals(List.of(1L, 2L, 3L), processed);

        PeerMessage unknown =
                new PeerMessage(
                        MessageType.VOTE,
                        4,
                        clusterId,
                        groupId,
                        new NodeId("unknown"),
                        new byte[0]);
        assertEquals(PeerAdmission.REJECTED, inbox.receive(unknown));
        inbox.stop(new IllegalStateException("test stopped"));
        assertEquals(PeerAdmission.STOPPED, inbox.receive(first));
    }

    @Test
    void laggingVoterAdmitsKnownNewLeaderReplicationButNotItsVote() {
        ClusterId cluster = new ClusterId("cluster");
        GroupId group = new GroupId("group");
        NodeId local = new NodeId("local");
        NodeId oldPeer = new NodeId("old-peer");
        NodeId newLeader = new NodeId("new-leader");
        GroupMembership old = GroupMembership.bootstrap(GroupMembershipConfig.voters(Set.of(
                local,
                oldPeer)));
        ReplicaTopology topology = new ReplicaTopology(cluster, group, local, old,
                Map.of(local, new Endpoint("127.0.0.1", 20201),
                        oldPeer, new Endpoint("127.0.0.1", 20202),
                        newLeader, new Endpoint("127.0.0.1", 20203)));
        ReplicaInbox inbox = new ReplicaInbox(topology, 2);
        inbox.start();
        try {
            assertEquals(PeerAdmission.REJECTED, inbox.receive(new PeerMessage(
                    MessageType.VOTE, 1, cluster, group, newLeader, new byte[0])));
            assertEquals(PeerAdmission.ACCEPTED, inbox.receive(new PeerMessage(
                    MessageType.REPLICATION, 2, cluster, group, newLeader, new byte[0])));
            assertEquals(PeerAdmission.REJECTED, inbox.receive(new PeerMessage(
                    MessageType.REPLICATION, 3, cluster, group,
                    new NodeId("outside-cluster"), new byte[0])));
        } finally {
            inbox.stop(new IllegalStateException("test stopped"));
        }
    }
}

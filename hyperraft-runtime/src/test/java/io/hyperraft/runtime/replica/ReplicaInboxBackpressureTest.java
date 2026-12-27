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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.locks.LockSupport;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Verifies that admitted peer work survives overload under either queue policy.
 */
class ReplicaInboxBackpressureTest {
    @Test
    void aFullReservationWakesTheWaitingDispatcherWithoutAnAck() throws Exception {
        var inbox = inbox();
        var armed = new CountDownLatch(1);
        try (var dispatcher = Executors.newSingleThreadExecutor()) {
            var handled = dispatcher.submit(() -> {
                assertFalse(drainPeer(inbox, true));
                armed.countDown();
                var count = new AtomicLong();
                while (!Thread.currentThread().isInterrupted() && count.get() == 0) {
                    LockSupport.park(inbox);
                    inbox.stageAppend(1, AppendMailbox.Seal.FULL, batch -> {
                        assertFalse(Thread.holdsLock(inbox));
                        count.set(batch.size());
                        batch.forEach(request -> request.result().complete(null));
                    });
                }
                return count.get();
            });
            try {
                assertTrue(armed.await(3, TimeUnit.SECONDS));
                var results = new ArrayList<java.util.concurrent.CompletableFuture<?>>();
                for (int i = 0; i < 32; i++) {
                    results.add(inbox.append(new byte[] {1}));
                }
                assertEquals(32L, handled.get(3, TimeUnit.SECONDS));
                assertTrue(results.stream().allMatch(java.util.concurrent.CompletableFuture::isDone));
            } finally {
                handled.cancel(true);
                inbox.stop(new IllegalStateException("test complete"));
            }
        }
    }

    @Test
    void administrationLanesBoundAdmissionAndRetainPriorityUntilStop() {
        var inbox = inbox();
        var target = new NodeId("peer");
        var action = ReplicaInbox.MembershipAction.ADD_LEARNER;
        var pending = new ArrayList<java.util.concurrent.CompletableFuture<?>>();
        for (int i = 0; i < 32; i++) {
            pending.add(inbox.transferLeadership(target));
        }
        assertTrue(inbox.transferLeadership(target).isCompletedExceptionally());
        for (int i = 0; i < 128; i++) {
            pending.add(inbox.change(action, target));
        }
        assertTrue(inbox.change(action, target).isCompletedExceptionally());
        pending.forEach(item -> assertFalse(item.isDone()));
        assertTrue(inbox.drainBatch(peer -> fail(), batch -> fail(), change -> {
            assertSame(pending.get(32), change.result());
            assertFalse(Thread.holdsLock(inbox));
            change.result().complete(null);
        }, transfer -> fail()));
        var last = inbox.change(action, target);
        assertFalse(last.isDone());
        assertTrue(inbox.transferLeadership(target).isCompletedExceptionally());
        inbox.stop(new IllegalStateException("test finished"));
        assertTrue(last.isCompletedExceptionally());
        assertTrue(pending.remove(32).isDone());
        pending.forEach(item -> assertTrue(item.isCompletedExceptionally()));
    }

    @Test
    void admittedPeerWakesTheDispatcherAfterNormalAndOverlapChecks() throws Exception {
        try (var dispatcher = Executors.newSingleThreadExecutor()) {
            for (boolean overlap : List.of(false, true)) {
                var inbox = inbox();
                var ready = new CountDownLatch(1);
                var handled = dispatcher.submit(() -> {
                    assertFalse(drainPeer(inbox, overlap));
                    ready.countDown();
                    do {
                        LockSupport.park(inbox);
                    } while (!Thread.currentThread().isInterrupted() && !drainPeer(inbox, overlap));
                    return !Thread.currentThread().isInterrupted();
                });
                try {
                    assertTrue(ready.await(3, TimeUnit.SECONDS));
                    var response = new PeerMessage(MessageType.REPLICATION_RESULT, 1,
                            new ClusterId("inbox"), new GroupId("group"), new NodeId("peer"), new byte[0]);
                    assertEquals(PeerAdmission.ACCEPTED, inbox.receive(response));
                    assertTrue(handled.get(3, TimeUnit.SECONDS));
                } finally {
                    handled.cancel(true);
                    inbox.stop(new IllegalStateException("test complete"));
                }
            }
        }
    }

    private static boolean drainPeer(ReplicaInbox inbox, boolean overlap) {
        return overlap
                ? inbox.drainAcknowledgement(message -> true, ignored -> {})
                : inbox.drain(ignored -> {}, ignored -> {});
    }

    @Test
    void transferAdmittedDuringCarrierDecodeKeepsThePeerHeadQueued() {
        var inbox = inbox();
        var peer = new NodeId("peer");
        var head = new PeerMessage(MessageType.REPLICATION_RESULT, 1, new ClusterId("inbox"),
                new GroupId("group"), peer, new byte[0]);
        var append = inbox.append(new byte[] {1});
        assertEquals(PeerAdmission.ACCEPTED, inbox.receive(head));
        assertNull(inbox.takeCarryReply(message -> {
            assertFalse(Thread.holdsLock(inbox));
            inbox.transferLeadership(peer);
            return new PeerRequest<>(peer, message.requestId(),
                    new io.hyperraft.core.protocol.ReplicationResult(1, true));
        }));
        List<String> events = new ArrayList<>();
        assertTrue(inbox.drainBatch(ignored -> fail(), ignored -> fail(), ignored -> fail(),
                transfer -> {
                    events.add("transfer");
                    transfer.result().complete(peer);
                }));
        assertEquals(List.of("transfer"), events);
        assertTrue(inbox.drain(message -> assertSame(head, message), ignored -> fail()));
        inbox.stop(new IllegalStateException("test complete"));
        assertTrue(append.isCompletedExceptionally());
    }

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

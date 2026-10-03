package io.hyperraft.runtime.replica;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.membership.model.Member;
import io.hyperraft.core.membership.model.Membership;
import io.hyperraft.core.membership.model.MembershipRole;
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
    void peerIngressOnlyAdmitsAndProtocolHandlerRunsOnReplicaOwner() throws Exception {
        ClusterId clusterId = new ClusterId("owner-cluster");
        GroupId groupId = new GroupId("owner-group");
        NodeId local = new NodeId("local");
        NodeId peer = new NodeId("peer");
        Membership membership = Membership.stable(0, Set.of(
                new Member(local, MembershipRole.VOTER),
                new Member(peer, MembershipRole.VOTER)));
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
        Membership membership =
                Membership.stable(
                        0,
                        Set.of(
                                new Member(local, MembershipRole.VOTER),
                                new Member(peer, MembershipRole.VOTER)));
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
}

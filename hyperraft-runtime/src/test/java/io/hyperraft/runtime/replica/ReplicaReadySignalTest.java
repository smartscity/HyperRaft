package io.hyperraft.runtime.replica;

import static org.junit.jupiter.api.Assertions.*;

import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.membership.model.GroupMembership;
import io.hyperraft.core.membership.model.GroupMembershipConfig;
import io.hyperraft.observability.metric.InboxObservation;
import io.hyperraft.transport.peer.MessageType;
import io.hyperraft.transport.peer.PeerAdmission;
import io.hyperraft.transport.peer.PeerMessage;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.LockSupport;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * Verifies wake permits and shared ingress notification without owner callbacks.
 */
@Timeout(15)
class ReplicaReadySignalTest {
    @Test
    void signalBeforeParkRetainsItsPermit() throws Exception {
        var signal = new ReplicaReadySignal();
        assertWakesBeforePark(signal, signal::signal);
    }

    @Test
    void appendPeerAndControlAdmissionWakeTheSameOwner() throws Exception {
        var signal = new ReplicaReadySignal();
        var local = new NodeId("local");
        var peer = new NodeId("peer");
        var membership = GroupMembership.bootstrap(GroupMembershipConfig.voters(Set.of(local, peer)));
        var topology = new ReplicaTopology(new ClusterId("signal"), new GroupId("g"), local,
                membership, Map.of(local, new Endpoint("localhost", 21001),
                        peer, new Endpoint("localhost", 21002)));
        var inbox = new ReplicaInbox(topology, topology::membership, 8,
                InboxObservation.disabled(), signal);
        inbox.start();
        try {
            assertWakesBeforePark(signal, () -> assertFalse(inbox.append(new byte[1]).isDone()));
            assertWakesBeforePark(signal, () -> assertEquals(PeerAdmission.ACCEPTED,
                    inbox.receive(new PeerMessage(MessageType.VOTE, 1, topology.clusterId(),
                            topology.groupId(), peer, new byte[0]))));
            assertWakesBeforePark(signal, () -> assertFalse(inbox.change(
                    ReplicaInbox.MembershipAction.ADD_LEARNER, peer).isDone()));
            assertWakesBeforePark(signal, () -> assertFalse(inbox.replaceVoter(local, peer, true).isDone()));
            assertWakesBeforePark(signal, () -> assertFalse(inbox.transferLeadership(peer).isDone()));
            signal.observeOwner();
            assertSame(Thread.currentThread(), owner(signal));
        } finally {
            inbox.stop(new IllegalStateException("test stopped"));
        }
        assertNull(owner(signal), "inbox stop detaches the shared owner reference");
    }

    @Test
    void clearReleasesTheOwnerAndSubsequentSignalsAreHarmless() throws Exception {
        var signal = new ReplicaReadySignal();
        signal.observeOwner();
        assertSame(Thread.currentThread(), owner(signal));
        signal.clear();
        assertNull(owner(signal));
        assertDoesNotThrow(signal::signal);
    }

    private static Thread owner(ReplicaReadySignal signal) throws Exception {
        var owner = ReplicaReadySignal.class.getDeclaredField("owner");
        owner.setAccessible(true);
        return (Thread) owner.get(signal);
    }

    private static void assertWakesBeforePark(ReplicaReadySignal signal, Runnable publish) throws Exception {
        var bound = new CountDownLatch(1);
        var published = new AtomicBoolean();
        try (var executor = Executors.newSingleThreadExecutor()) {
            var parked = executor.submit(() -> {
                signal.observeOwner();
                bound.countDown();
                while (!published.get()) {
                    Thread.onSpinWait();
                }
                LockSupport.parkNanos(TimeUnit.SECONDS.toNanos(5));
            });
            try {
                assertTrue(bound.await(2, TimeUnit.SECONDS));
                publish.run();
            } finally {
                published.set(true);
            }
            parked.get(2, TimeUnit.SECONDS);
        } finally {
            signal.clear();
        }
    }
}

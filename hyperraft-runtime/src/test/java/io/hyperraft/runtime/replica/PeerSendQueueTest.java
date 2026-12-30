package io.hyperraft.runtime.replica;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.hyperraft.core.identity.NodeId;
import io.hyperraft.observability.metric.QueueSlot;
import org.junit.jupiter.api.Test;

class PeerSendQueueTest {
    @Test
    void deduplicatesRetriesAndRejectsWorkBeyondItsPeerBound() {
        PeerSendQueue sends = new PeerSendQueue(2);
        NodeId first = new NodeId("first");
        NodeId second = new NodeId("second");
        sends.offer(first);
        sends.offer(second);
        sends.offer(first);
        assertThrows(IllegalStateException.class,
                () -> sends.offer(new NodeId("third")));
        assertEquals(first, sends.poll());
        assertEquals(second, sends.poll());
        assertNull(sends.poll());
    }

    @Test
    void observationFollowsDistinctAdmissionDrainAndClear() {
        CountingSlot observation = new CountingSlot();
        PeerSendQueue sends = new PeerSendQueue(2, observation);
        NodeId first = new NodeId("first");
        sends.offer(first);
        sends.offer(first);
        sends.offer(new NodeId("second"));
        assertThrows(IllegalStateException.class,
                () -> sends.offer(new NodeId("third")));
        sends.poll();
        sends.clear();
        assertEquals(2, observation.admitted);
        assertEquals(1, observation.drained);
        assertEquals(1, observation.cleared);
        assertEquals(1, observation.rejected);
    }

    @Test
    void deferredPeersShareOneStorageTurnAndDoNotSurviveLeadershipLoss() {
        PeerSendQueue sends = new PeerSendQueue(2);
        var first = new NodeId("first");
        var second = new NodeId("second");
        sends.defer(first);
        sends.defer(second);
        sends.defer(first);
        assertEquals(2, sends.size());
        org.junit.jupiter.api.Assertions.assertTrue(sends.needsStorage());
        org.junit.jupiter.api.Assertions.assertTrue(sends.claimStorageTurn());
        org.junit.jupiter.api.Assertions.assertFalse(sends.claimStorageTurn());
        assertEquals(first, sends.poll());
        sends.defer(first);
        sends.clear();
        org.junit.jupiter.api.Assertions.assertFalse(sends.needsStorage());
        assertNull(sends.poll());
    }

    @Test
    void oneCommitAttemptCannotConsumeOrRenewTheColdReadTurn() {
        var sends = new PeerSendQueue(2);
        var slow = new NodeId("slow");
        var next = new NodeId("next");
        sends.offer(slow);
        assertFalse(sends.claimCommitCarrier());
        sends.defer(slow);
        assertTrue(sends.claimCommitCarrier());
        for (int i = 0; i < 128; i++) {
            sends.defer(next);
            sends.defer(slow);
            assertFalse(sends.claimCommitCarrier());
            assertTrue(sends.needsStorage());
        }
        assertTrue(sends.claimStorageTurn());
        assertEquals(slow, sends.poll());
        assertEquals(next, sends.poll());
        assertFalse(sends.claimStorageTurn());
        sends.defer(next);
        assertTrue(sends.claimCommitCarrier());
    }

    @Test
    void snapshotAndShutdownRetainPriorityOverCarrierAttempts() {
        var sends = new PeerSendQueue(2);
        var slow = new NodeId("slow");
        var snapshot = new NodeId("snapshot");
        sends.defer(slow);
        sends.deferSnapshot(snapshot);
        sends.defer(slow);
        assertFalse(sends.claimCommitCarrier());
        assertTrue(sends.claimStorageTurn());
        assertEquals(slow, sends.poll());
        assertEquals(snapshot, sends.poll());
        sends.deferSnapshot(snapshot);
        assertFalse(sends.claimCommitCarrier());
        sends.clear();
        assertFalse(sends.needsStorage());
        assertFalse(sends.claimCommitCarrier());
        assertNull(sends.poll());
    }

    @Test
    void rejectedDeferralCannotGrantOrResetPublicationCredit() {
        var sends = new PeerSendQueue(1);
        var slow = new NodeId("slow");
        var rejected = new NodeId("rejected");
        sends.offer(slow);
        assertThrows(IllegalStateException.class, () -> sends.defer(rejected));
        assertFalse(sends.needsStorage());
        sends.defer(slow);
        assertTrue(sends.claimCommitCarrier());
        assertThrows(IllegalStateException.class, () -> sends.deferSnapshot(rejected));
        assertFalse(sends.claimCommitCarrier());
        assertTrue(sends.claimStorageTurn());
        assertEquals(slow, sends.poll());
    }

    private static final class CountingSlot implements QueueSlot {
        private int admitted;
        private int drained;
        private long cleared;
        private int rejected;

        @Override
        public void admitted() {
            admitted++;
        }

        @Override
        public void drained() {
            drained++;
        }

        @Override
        public void cleared(long count) {
            cleared += count;
        }

        @Override
        public void rejected() {
            rejected++;
        }

        @Override
        public void close() {
        }
    }
}

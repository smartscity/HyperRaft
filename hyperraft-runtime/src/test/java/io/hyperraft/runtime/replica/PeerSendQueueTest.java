package io.hyperraft.runtime.replica;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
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

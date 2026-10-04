package io.hyperraft.runtime.replica;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.hyperraft.core.identity.NodeId;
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
}

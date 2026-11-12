package io.hyperraft.transport.aeron.peer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.hyperraft.transport.peer.PeerProtocolCodec;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

final class DirectFramePoolTest {
    @Test
    void reusesStorageAndRetainsOnlyTheExactOfferLength() {
        try (DirectFramePool pool = new DirectFramePool(1)) {
            assertEquals(4096, pool.retainedBytes());
            DirectFramePool.Lease first = pool.acquire(100);
            long address = first.bytes().addressOffset();
            assertEquals(100, first.bytes().capacity());
            assertTrue(first.bytes().byteBuffer().isDirect());
            assertNull(pool.acquire(1));
            first.close();
            first.close();
            try (DirectFramePool.Lease second = pool.acquire(200)) {
                assertEquals(address, second.bytes().addressOffset());
                assertEquals(200, second.bytes().capacity());
                first.close();
                assertNull(pool.acquire(1), "an old handle must not return a newer lease");
            }
            assertThrows(IllegalStateException.class, first::bytes);
        }
    }

    @Test
    void capsActivePlusCachedNativeMemoryAndFreesAfterCloseAndLeaseReturn() {
        DirectFramePool pool = new DirectFramePool(4096);
        List<DirectFramePool.Lease> leases = new ArrayList<>();
        for (int index = 0; index < 32; index++) {
            DirectFramePool.Lease lease = pool.acquire(PeerProtocolCodec.MAX_FRAME_BYTES);
            assertNotNull(lease);
            leases.add(lease);
        }
        assertNull(pool.acquire(1));
        long bound = 32L * PeerProtocolCodec.MAX_FRAME_BYTES;
        assertEquals(bound, pool.retainedBytes());
        leases.getFirst().close();
        assertEquals(bound, pool.retainedBytes(), "idle buffers count towards the bound");
        pool.close();
        assertEquals(bound - PeerProtocolCodec.MAX_FRAME_BYTES, pool.retainedBytes());
        leases.forEach(DirectFramePool.Lease::close);
        assertEquals(0, pool.retainedBytes());
        pool.close();
        assertThrows(IllegalStateException.class, () -> pool.acquire(1));
    }

    @Test
    void rejectsLengthsOutsideTheWireBound() {
        try (DirectFramePool pool = new DirectFramePool(1)) {
            assertThrows(IllegalArgumentException.class, () -> pool.acquire(0));
            assertThrows(IllegalArgumentException.class,
                    () -> pool.acquire(PeerProtocolCodec.MAX_FRAME_BYTES + 1));
        }
    }
}

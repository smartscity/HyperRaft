package io.hyperraft.benchmark;

import static org.junit.jupiter.api.Assertions.*;

import io.hyperraft.core.identity.GroupId;
import java.nio.ByteBuffer;
import org.junit.jupiter.api.Test;

/**
 * Guards envelope bounds and separates routing metadata from replicated bytes.
 */
final class JraftCounterRequestTest {
    @Test
    void groupEnvelopePreservesPayloadAtBothBoundsAndOwnsItsBytes() {
        for (int size : new int[] {12, 32, 16384}) {
            byte[] payload = new CounterCodec().encode(new CounterCodec().command(size));
            byte[] expected = payload.clone();
            var request = new JraftCounterRequest(new GroupId("group-500"), payload);
            payload[0] = 99;
            byte[] returned = request.payload();
            returned[0] = 88;
            var decoded = JraftCounterRequest.decode(request.encode());
            assertEquals(request.group(), decoded.group());
            assertArrayEquals(expected, decoded.payload());
            assertEquals(size + 4 + 9, request.encode().length);
        }
    }

    @Test
    void malformedLengthsNamesAndOversizePayloadFailBeforeDispatch() {
        for (byte[] malformed : new byte[][] {new byte[0], new byte[16], new byte[16469],
                ByteBuffer.allocate(32).putInt(Integer.MAX_VALUE).array(),
                ByteBuffer.allocate(32).putInt(-1).array(),
                ByteBuffer.allocate(17).putInt(1).put((byte) 0xff).array()}) {
            assertThrows(IllegalArgumentException.class, () -> JraftCounterRequest.decode(malformed));
        }
        assertThrows(IllegalArgumentException.class,
                () -> new JraftCounterRequest(new GroupId("../escape"), new byte[12]));
        assertThrows(IllegalArgumentException.class,
                () -> new JraftCounterRequest(new GroupId("group"), new byte[16385]));
    }
}

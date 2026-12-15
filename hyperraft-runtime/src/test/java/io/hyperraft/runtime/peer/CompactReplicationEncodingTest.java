package io.hyperraft.runtime.peer;

import static org.junit.jupiter.api.Assertions.*;

import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.core.log.LogEntryKind;
import io.hyperraft.core.protocol.Replication;
import io.hyperraft.transport.peer.PeerProtocolCodec;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;

/**
 * Checks V3 replication payloads independently of the transport envelope.
 */
@ResourceLock(Resources.SYSTEM_PROPERTIES)
final class CompactReplicationEncodingTest {
    private static final String OPTION = "hyperraft.experimental.compactEncoding";

    private static Function<Replication, byte[]> select(boolean compact) {
        String previous = System.setProperty(OPTION, Boolean.toString(compact));
        try {
            return RaftPeerCodec.replicationEncoder();
        } finally {
            if (previous == null) {
                System.clearProperty(OPTION);
            } else {
                System.setProperty(OPTION, previous);
            }
        }
    }

    private static Replication request(LogEntry... entries) {
        return new Replication(5, new NodeId("L"), 0, 0, 0, List.of(entries));
    }

    private static void assertEquivalent(Replication request) {
        var direct = select(true);
        var reference = select(false);
        byte[] body = direct.apply(request);
        assertArrayEquals(RaftPeerCodec.encode(request), body);
        assertArrayEquals(reference.apply(request), body);
        assertEquals(request, RaftPeerCodec.replication(body));
    }

    @Test
    void mixedEntryKindsAndUtf8LeaderMatchFixedV3Bytes() {
        var request = new Replication(3, new NodeId("α"), 1, 1, 1, List.of(
                new LogEntry(2, 1, new byte[] {0, -1}),
                new LogEntry(3, 2, LogEntryKind.NO_OP, new byte[0]),
                new LogEntry(4, 3, LogEntryKind.CONFIGURATION, new byte[] {9})));
        var expected = HexFormat.of().parseHex(
                "03" + "0000000000000003" + "0000000000000001" + "0000000000000001"
                        + "0000000000000001" + "00000002ceb1" + "00000003"
                        + "0000000000000002" + "0000000000000001" + "01" + "0000000200ff"
                        + "0000000000000003" + "0000000000000002" + "02" + "00000000"
                        + "0000000000000004" + "0000000000000003" + "03" + "0000000109");
        assertArrayEquals(expected, select(true).apply(request));
        assertEquivalent(request);
        expected[0] = 2;
        assertThrows(IllegalArgumentException.class, () -> RaftPeerCodec.replication(expected));
    }

    @Test
    void heartbeatMaximumCountEmptyEntryAndOldVersionRemainReadable() {
        assertEquivalent(request());
        assertEquivalent(request(new LogEntry(1, 1, new byte[0])));
        var entries = new LogEntry[128];
        for (int i = 0; i < entries.length; i++) {
            entries[i] = new LogEntry(i + 1, 3, new byte[] {(byte) i});
        }
        var request = request(entries);
        assertEquivalent(request);
        var legacy = select(true).apply(request);
        legacy[0] = 2;
        assertEquals(request, RaftPeerCodec.replication(legacy));
    }

    @Test
    void exactPayloadLimitWorksAndOneExtraByteIsRejectedBeforeEmission() {
        int remaining = PeerProtocolCodec.MAX_PAYLOAD_BYTES - 42 - 2 * 21 - 32768;
        var first = new LogEntry(1, 3, new byte[32768]);
        var exact = request(first, new LogEntry(2, 3, new byte[remaining]));
        assertEquivalent(exact);
        assertEquals(PeerProtocolCodec.MAX_PAYLOAD_BYTES, select(true).apply(exact).length);
        for (var encode : List.of(select(false), select(true))) {
            assertThrows(IllegalArgumentException.class, () -> encode.apply(
                    request(first, new LogEntry(2, 3, new byte[remaining + 1]))));
            assertThrows(IllegalArgumentException.class,
                    () -> encode.apply(request(new LogEntry(1, 1, new byte[32769]))));
        }
    }

    @Test
    void outboundArraysAndCallerBuffersCannotMutateTheEntry() {
        byte[] input = {1, 2, 3};
        var entry = new LogEntry(1, 2, input);
        input[0] = 8;
        entry.payload()[1] = 9;
        byte[] destination = {-1, 0, 0, 0, -1};
        entry.copyPayloadTo(destination, 1);
        assertArrayEquals(new byte[] {-1, 1, 2, 3, -1}, destination);
        for (int offset : new int[] {-1, 3, Integer.MAX_VALUE}) {
            assertThrows(IndexOutOfBoundsException.class, () -> entry.copyPayloadTo(destination, offset));
        }
        assertArrayEquals(new byte[] {-1, 1, 2, 3, -1}, destination);
        destination[1] = 0;
        var encode = select(true);
        var request = request(entry);
        byte[] body = encode.apply(request);
        Arrays.fill(body, (byte) 0);
        assertArrayEquals(new byte[] {1, 2, 3}, entry.payload());
        assertEquals(request, RaftPeerCodec.replication(encode.apply(request)));
    }

    @Test
    void malformedLengthsKindsAndTruncatedInputsStayInvalid() {
        var body = select(true).apply(request(new LogEntry(1, 1, new byte[] {7})));
        for (int i = 0; i < body.length; i++) {
            var truncated = Arrays.copyOf(body, i);
            assertThrows(IllegalArgumentException.class, () -> RaftPeerCodec.replication(truncated));
        }
        var trailing = Arrays.copyOf(body, body.length + 1);
        assertThrows(IllegalArgumentException.class, () -> RaftPeerCodec.replication(trailing));
        var badKind = body.clone();
        badKind[body.length - 6] = 0;
        assertThrows(IllegalArgumentException.class, () -> RaftPeerCodec.replication(badKind));
        for (int length : new int[] {-1, 2, Integer.MAX_VALUE}) {
            var malformed = body.clone();
            ByteBuffer.wrap(malformed).putInt(body.length - 5, length);
            assertThrows(IllegalArgumentException.class, () -> RaftPeerCodec.replication(malformed));
        }
    }
}

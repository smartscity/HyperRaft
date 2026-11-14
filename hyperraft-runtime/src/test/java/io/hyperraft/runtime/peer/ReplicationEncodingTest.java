package io.hyperraft.runtime.peer;

import static org.junit.jupiter.api.Assertions.*;

import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.core.log.LogEntryKind;
import io.hyperraft.core.protocol.Replication;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import org.junit.jupiter.api.Test;

class ReplicationEncodingTest {
    @Test
    void existingV3GoldenBytesSurviveDirectEncodingAndCallerMutation() {
        byte[] payload = {(byte) 0xaa, (byte) 0xbb};
        var entries = new ArrayList<>(List.of(new LogEntry(2, 2, payload),
                new LogEntry(3, 2, LogEntryKind.NO_OP, new byte[0]),
                new LogEntry(4, 2, LogEntryKind.CONFIGURATION, new byte[] {1})));
        var request = new Replication(2, new NodeId("L"), 1, 1, 1, entries);
        var encoding = RaftPeerCodec.prepareReplication(request);
        entries.clear();
        payload[0] = 0;
        byte[] golden = HexFormat.of().parseHex("03"
                + "0000000000000002000000000000000100000000000000010000000000000001"
                + "000000014c00000003"
                + "000000000000000200000000000000020100000002aabb"
                + "000000000000000300000000000000020200000000"
                + "00000000000000040000000000000002030000000101");
        assertArrayEquals(golden, RaftPeerCodec.encode(request));
        for (ByteBuffer target : new ByteBuffer[] {
                ByteBuffer.allocate(golden.length + 7), ByteBuffer.allocateDirect(golden.length + 7)}) {
            target.order(ByteOrder.LITTLE_ENDIAN).position(7);
            encoding.writeTo(target);
            assertEquals(7 + golden.length, target.position());
            assertEquals(ByteOrder.LITTLE_ENDIAN, target.order());
            byte[] actual = new byte[golden.length];
            target.position(7).get(actual);
            assertArrayEquals(golden, actual);
            assertEquals(request, RaftPeerCodec.replication(actual));
        }
    }

    @Test
    void rejectsOversizeAndShortTargetsAndRetainsHeartbeatRepresentation() {
        var heartbeat = new Replication(1, new NodeId("L"), 1, 1, 1, List.of());
        var encoding = RaftPeerCodec.prepareReplication(heartbeat);
        ByteBuffer shortTarget = ByteBuffer.allocate(encoding.length() - 1);
        assertThrows(IllegalArgumentException.class, () -> encoding.writeTo(shortTarget));
        assertEquals(0, shortTarget.position());
        assertArrayEquals(new byte[shortTarget.capacity()], shortTarget.array());
        assertEquals(heartbeat, RaftPeerCodec.replication(RaftPeerCodec.encode(heartbeat)));
        assertThrows(IllegalArgumentException.class, () -> RaftPeerCodec.prepareReplication(
                new Replication(1, new NodeId("L"), 0, 0, 0,
                        List.of(new LogEntry(1, 1, new byte[32769])))));
        assertThrows(IllegalArgumentException.class, () -> RaftPeerCodec.prepareReplication(
                new Replication(1, new NodeId("L"), 0, 0, 0,
                        List.of(new LogEntry(1, 1, new byte[32768]), new LogEntry(2, 1, new byte[32768])))));
    }
}

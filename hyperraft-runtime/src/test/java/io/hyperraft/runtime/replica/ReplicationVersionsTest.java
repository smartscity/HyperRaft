package io.hyperraft.runtime.replica;

import static org.junit.jupiter.api.Assertions.*;

import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.core.protocol.Replication;
import io.hyperraft.runtime.peer.RaftPeerCodec;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;

/**
 * Exercises legacy-only members, rollback and malformed negotiated data.
 */
@ResourceLock(Resources.SYSTEM_PROPERTIES)
final class ReplicationVersionsTest {
    private static final NodeId LEADER = new NodeId("node-1");
    private static final NodeId PEER = new NodeId("node-2");
    private static final NodeId OLD = new NodeId("node-3");
    private static final String OPTION = "hyperraft.experimental.compactRun";

    private static Replication request(long term) {
        var entries = new ArrayList<LogEntry>();
        for (int index = 1; index <= 32; index++) {
            byte[] data = new byte[29];
            data[0] = (byte) index;
            entries.add(new LogEntry(index + 47, term, data));
        }
        return new Replication(term, LEADER, 47, 1, 39, entries);
    }

    @Test
    void exchangeIsScopedAndNotAReplicationOrVote() {
        var queries = new ArrayList<byte[]>();
        var echoes = new ArrayList<byte[]>();
        var leader = new ReplicationVersions(Set.of(PEER, OLD),
                (peer, data) -> queries.add(data), RaftPeerCodec::encode);
        var follower = new ReplicationVersions(Set.of(LEADER),
                (peer, data) -> echoes.add(data), RaftPeerCodec::encode);
        var next = request(4);
        assertArrayEquals(RaftPeerCodec.encode(next), leader.encode(PEER, next));
        assertTrue(queries.isEmpty());
        leader.afterOffer(PEER, next.term());
        assertThrows(IllegalArgumentException.class, () -> RaftPeerCodec.replication(queries.getFirst()));
        follower.receive(OLD, queries.getFirst());
        follower.receive(LEADER, new byte[21]);
        assertTrue(echoes.isEmpty());
        follower.receive(LEADER, queries.getFirst());
        assertEquals(1, echoes.size());
        leader.receive(OLD, echoes.getFirst());
        assertEquals(3, leader.encode(PEER, next)[0]);
        assertEquals(3, leader.encode(OLD, next)[0]);
        leader.receive(PEER, echoes.getFirst());
        assertEquals(4, leader.encode(PEER, next)[0]);
        assertEquals(3, leader.encode(OLD, next)[0]);
        leader.forget(PEER);
        leader.afterOffer(PEER, next.term());
        assertArrayEquals(RaftPeerCodec.encode(next), leader.encode(PEER, next));
        leader.receive(PEER, echoes.getFirst());
        assertEquals(3, leader.encode(PEER, next)[0]);
        follower.receive(LEADER, queries.getLast());
        leader.receive(PEER, echoes.getLast());
        assertEquals(4, leader.encode(PEER, next)[0]);
        assertEquals(3, leader.encode(PEER, request(5))[0]);
        leader.reset();
        leader.receive(PEER, echoes.getLast());
        assertEquals(3, leader.encode(PEER, next)[0]);
    }

    @Test
    void reconstructsAllBytesAndRejectsMalformedRuns() {
        var request = request(4);
        byte[] body = RaftPeerCodec.encodeRun(request);
        assertEquals(1143, body.length);
        String prior = System.clearProperty(OPTION);
        try {
            assertThrows(IllegalArgumentException.class, () -> RaftPeerCodec.replication(body));
            System.setProperty(OPTION, "true");
            assertEquals(request, RaftPeerCodec.replication(body));
            for (int size : List.of(0, 1, 46, 47, 53, 55, body.length - 1, body.length + 1)) {
                assertThrows(IllegalArgumentException.class,
                        () -> RaftPeerCodec.replication(Arrays.copyOf(body, size)));
            }
            for (byte[] invalid : List.of(ByteBuffer.wrap(body.clone()).putLong(9, Long.MAX_VALUE).array(),
                    ByteBuffer.wrap(body.clone()).putInt(43, 129).array(),
                    ByteBuffer.wrap(body.clone()).putInt(43, 0).array(),
                    ByteBuffer.wrap(body.clone()).putLong(47, 5).array(),
                    ByteBuffer.wrap(body.clone()).put(55, (byte) 2).array(),
                    ByteBuffer.wrap(body.clone()).putInt(56, -1).array())) {
                assertThrows(IllegalArgumentException.class, () -> RaftPeerCodec.replication(invalid));
            }
        } finally {
            if (prior == null) {
                System.clearProperty(OPTION);
            } else {
                System.setProperty(OPTION, prior);
            }
        }
    }

    @Test
    void retainsLegacyForMixedTermsAndHeartbeats() {
        var mixed = new Replication(4, LEADER, 0, 0, 0,
                List.of(new LogEntry(1, 1, new byte[1]), new LogEntry(2, 4, new byte[1])));
        var heartbeat = new Replication(4, LEADER, 0, 0, 0, List.of());
        for (var request : List.of(mixed, heartbeat)) {
            assertArrayEquals(RaftPeerCodec.encode(request), RaftPeerCodec.encodeRun(request));
        }
    }
}

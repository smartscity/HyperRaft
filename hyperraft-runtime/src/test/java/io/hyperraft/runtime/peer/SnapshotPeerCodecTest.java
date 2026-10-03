package io.hyperraft.runtime.peer;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.identity.SnapshotId;
import io.hyperraft.core.protocol.InstallSnapshotChunk;
import io.hyperraft.core.protocol.InstallSnapshotResult;
import io.hyperraft.core.snapshot.Snapshot;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

/** Verifies bounded versioned Snapshot wire messages and malformed input rejection. */
class SnapshotPeerCodecTest {
    private static final Snapshot SNAPSHOT = new Snapshot(
            new SnapshotId("a".repeat(64)), new GroupId("group-a"), 42, 3);

    @Test
    void chunkAndResultRoundTripAtMaximumBound() {
        byte[] data = new byte[InstallSnapshotChunk.MAX_DATA_BYTES];
        Arrays.fill(data, (byte) 7);
        InstallSnapshotChunk original = new InstallSnapshotChunk(4, new NodeId("node-a"),
                SNAPSHOT, data.length, 0, data, true);

        InstallSnapshotChunk decoded = SnapshotPeerCodec.chunk(SnapshotPeerCodec.encode(original));
        assertEquals(original.term(), decoded.term());
        assertEquals(original.leaderId(), decoded.leaderId());
        assertEquals(original.snapshot(), decoded.snapshot());
        assertEquals(original.payloadLength(), decoded.payloadLength());
        assertArrayEquals(data, decoded.data());

        InstallSnapshotResult result = new InstallSnapshotResult(4,
                SNAPSHOT.snapshotId(), data.length, 42,
                InstallSnapshotResult.Status.INSTALLED);
        assertEquals(result, SnapshotPeerCodec.result(SnapshotPeerCodec.encode(result)));
    }

    @Test
    void unknownVersionTruncationAndOversizedChunkFailClosed() {
        byte[] encoded = SnapshotPeerCodec.encode(new InstallSnapshotChunk(4,
                new NodeId("node-a"), SNAPSHOT, 1, 0, new byte[] {1}, true));
        encoded[0] = 99;
        assertThrows(IllegalArgumentException.class, () -> SnapshotPeerCodec.chunk(encoded));
        assertThrows(IllegalArgumentException.class,
                () -> SnapshotPeerCodec.chunk(new byte[] {1, 0}));
        assertThrows(IllegalArgumentException.class,
                () -> new InstallSnapshotChunk(4, new NodeId("node-a"), SNAPSHOT,
                        32_769, 0, new byte[32_769], true));
    }
}

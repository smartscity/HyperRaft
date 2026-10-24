package io.hyperraft.runtime.peer;

import static org.junit.jupiter.api.Assertions.*;

import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.leadership.ReplicaIncarnation;
import io.hyperraft.core.leadership.TransferPurpose;
import io.hyperraft.core.leadership.TransferTicket;
import io.hyperraft.core.leadership.TransferIntent;
import io.hyperraft.core.protocol.TicketedTimeoutNow;
import io.hyperraft.core.protocol.TimeoutNow;
import java.util.Arrays;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class TransferPeerCodecTest {
    @Test
    void bindsEveryTicketFieldAndRejectsLegacyTruncationAndTrailingBytes() {
        var ticket = new TransferTicket(UUID.randomUUID(), new ClusterId("c"), new GroupId("g"),
                new NodeId("a"), ReplicaIncarnation.fresh(), 42, 7,
                new NodeId("b"), ReplicaIncarnation.fresh(), 9007199254740993L,
                "c".repeat(64), TransferIntent.digest(new ClusterId("c"), new GroupId("g"),
                        new NodeId("b"), TransferPurpose.TRANSFER), TransferPurpose.TRANSFER, null);
        var trigger = new TicketedTimeoutNow(ticket, 9007199254740994L);
        byte[] encoded = TransferPeerCodec.encode(trigger);
        assertEquals(trigger, TransferPeerCodec.decode(encoded));
        assertThrows(IllegalArgumentException.class,
                () -> TransferPeerCodec.decode(RaftPeerCodec.encode(new TimeoutNow(42, 100))));
        assertThrows(IllegalArgumentException.class,
                () -> TransferPeerCodec.decode(Arrays.copyOf(encoded, encoded.length - 1)));
        assertThrows(IllegalArgumentException.class,
                () -> TransferPeerCodec.decode(Arrays.copyOf(encoded, encoded.length + 1)));
        encoded[0] = 2;
        assertThrows(IllegalArgumentException.class, () -> TransferPeerCodec.decode(encoded));
    }
}

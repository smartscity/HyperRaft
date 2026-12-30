package io.hyperraft.runtime.replica;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.hyperraft.transport.peer.MessageType;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/**
 * CW88. A durable notification belongs to one dispatcher pass and one group.
 */
final class FollowerApplyHandoffTest {
    @Test
    void acknowledgeAndHandOffNextReplicationBeforeOneStateWake() {
        var order = new ArrayList<String>();
        var follower = new FollowerApplyHandoff(true, () -> order.add("state"));
        follower.run();
        order.add("ack");
        follower.beforePeer(MessageType.REPLICATION);
        order.add("submit");
        follower.run();
        follower.flush();
        follower.flush();
        assertEquals(List.of("ack", "submit", "state"), order);
    }

    @Test
    void controlAndSnapshotIngressFenceTheSignalWithoutCrossingGroups() {
        var count = new AtomicInteger();
        var first = new FollowerApplyHandoff(true, count::incrementAndGet);
        var other = new FollowerApplyHandoff(true, count::incrementAndGet);
        for (var type : MessageType.values()) {
            if (type == MessageType.REPLICATION) {
                continue;
            }
            int before = count.get();
            first.run();
            other.flush();
            assertEquals(before, count.get());
            first.beforePeer(type);
            assertEquals(before + 1, count.get());
        }
    }

    @Test
    void failedNotificationIsNotReusedAndPlainPolicyStaysImmediate() {
        var count = new AtomicInteger();
        var plain = new FollowerApplyHandoff(false, count::incrementAndGet);
        plain.run();
        assertEquals(1, count.get());
        var follower = new FollowerApplyHandoff(true, () -> {
            count.incrementAndGet();
            throw new IllegalStateException("stripe failed");
        });
        follower.flush();
        assertEquals(1, count.get());
        follower.run();
        assertThrows(IllegalStateException.class, follower::flush);
        follower.flush();
        assertEquals(2, count.get());
    }
}

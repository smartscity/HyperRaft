package io.hyperraft.benchmark;

import static org.junit.jupiter.api.Assertions.*;
import java.util.List;
import org.junit.jupiter.api.Test;

class SingleWriteReadinessTest {
    private static SingleWriteReadiness.Replica replica(String node, boolean leader,
            long last, long commit, long apply, boolean healthy) {
        return new SingleWriteReadiness.Replica(node, "a", leader, last, commit, apply, healthy);
    }

    @Test
    void requiresEveryReplicaToFinishStartup() {
        var leader = replica("a", true, 1, 1, 1, true);
        var follower = replica("b", false, 1, 1, 1, true);
        assertTrue(new SingleWriteReadiness.Snapshot(1,
                List.of(leader, follower, replica("c", false, 1, 1, 1, true))).converged());
        for (var incomplete : List.of(replica("c", false, 1, 0, 0, true),
                replica("c", false, 1, 1, 0, true), replica("c", false, 0, 0, 0, true),
                replica("c", false, 2, 1, 1, true), replica("c", false, 1, 1, 1, false),
                replica("c", true, 1, 1, 1, true),
                new SingleWriteReadiness.Replica("c", "b", false, 1, 1, 1, true))) {
            assertFalse(new SingleWriteReadiness.Snapshot(1, List.of(leader, follower, incomplete)).converged());
        }
        assertFalse(new SingleWriteReadiness.Snapshot(0, List.of(leader, follower)).converged());
    }
}

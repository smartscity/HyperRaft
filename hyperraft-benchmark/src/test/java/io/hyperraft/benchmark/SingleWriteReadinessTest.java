package io.hyperraft.benchmark;

import static org.junit.jupiter.api.Assertions.*;
import java.util.List;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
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

    @Test
    void waitsForTaskFinalizationAfterBusinessReceiptBeforeTakingFinalSnapshot() {
        var before = new SingleWriteReadiness.Snapshot(1, List.of(replica("a", true, 1, 1, 1, true),
                replica("b", false, 1, 1, 1, true), replica("c", false, 1, 1, 1, true)));
        var pending = new SingleWriteReadiness.Snapshot(1, List.of(replica("a", true, 2, 2, 2, true),
                replica("b", false, 2, 2, 2, true), replica("c", false, 2, 2, 2, false)));
        var complete = new SingleWriteReadiness.Snapshot(1, List.of(replica("a", true, 2, 2, 2, true),
                replica("b", false, 2, 2, 2, true), replica("c", false, 2, 2, 2, true)));
        var calls = new AtomicInteger();
        assertEquals(complete, SingleWriteReadiness.awaitCompletion(
                () -> calls.getAndIncrement() == 0 ? pending : complete, before, Duration.ofSeconds(1)));
        assertEquals(2, calls.get());
        assertThrows(IllegalStateException.class, () -> SingleWriteReadiness.awaitCompletion(
                () -> new SingleWriteReadiness.Snapshot(2, complete.replicas()), before, Duration.ofSeconds(1)));
        assertThrows(IllegalStateException.class, () -> SingleWriteReadiness.awaitCompletion(
                () -> pending, before, Duration.ofMillis(5)));
    }
}

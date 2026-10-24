package io.hyperraft.benchmark;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.hyperraft.client.HyperRaftClient;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.LongAdder;
import org.junit.jupiter.api.Test;

/**
 * Tests the shared verifier against incomplete, inconsistent and ambiguous observations.
 */
final class BenchmarkTargetTest {
    private static final GroupId GROUP = new GroupId("group-1");

    @Test
    void rejectsMissingAndDuplicateReplicaObservations() {
        ObservedTarget target = new ObservedTarget();
        target.samples.removeLast();
        assertThrows(IllegalStateException.class, () -> target.verify(Map.of(GROUP, 0L), Duration.ZERO));
        target.samples.add(target.samples.getFirst());
        assertThrows(IllegalStateException.class, target::leadership);
    }

    @Test
    void requiresHealthySingleLeader() {
        ObservedTarget target = new ObservedTarget();
        assertTrue(target.leadership().get(GROUP).startsWith("node-1:"));
        target.samples.set(1, sample(2, "LEADER", 0));
        assertThrows(IllegalStateException.class, target::leadership);
    }

    @Test
    void unknownOutcomesRequireAllReplicasToAgreeWithinBounds() {
        ObservedTarget target = new ObservedTarget();
        LongAdder unknown = new LongAdder();
        unknown.increment();
        target.samples.replaceAll(value -> sample(Integer.parseInt(value.node().value().substring(5)), value.role(), 1));
        target.verifyAmbiguous(Map.of(GROUP, 0L), Map.of(GROUP, unknown), Duration.ZERO);
        target.samples.set(2, sample(3, "FOLLOWER", 0));
        assertThrows(IllegalStateException.class, () -> target.verifyAmbiguous(
                Map.of(GROUP, 0L), Map.of(GROUP, unknown), Duration.ZERO));
    }

    private static ReplicaSample sample(int node, String role, long counter) {
        return new ReplicaSample(new NodeId("node-" + node), GROUP, role, 1, 1,
                counter, counter, true, null, 0, false, counter);
    }

    private static final class ObservedTarget extends BenchmarkTarget {
        private final List<ReplicaSample> samples = new ArrayList<>(List.of(
                sample(1, "LEADER", 0), sample(2, "FOLLOWER", 0), sample(3, "FOLLOWER", 0)));

        @Override
        List<GroupId> groups() {
            return List.of(GROUP);
        }

        @Override
        List<NodeId> nodes() {
            return List.of(new NodeId("node-1"), new NodeId("node-2"), new NodeId("node-3"));
        }

        @Override
        HyperRaftClient client(int maxInflight) {
            throw new UnsupportedOperationException();
        }

        @Override
        List<ReplicaSample> observations() {
            return List.copyOf(samples);
        }

        @Override
        public void close() {
        }
    }
}

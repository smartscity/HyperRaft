package io.hyperraft.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.transport.codec.DefaultCommandCodec;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Identifies one applied business command across snapshot capture and migration.
 *
 * <p>The source and destination have independent Apply stripes. Advancing past
 * an index alone cannot prove that the original command survived a term change.
 */
record RebalanceSnapshotWrite(GroupId group, LogEntry entry, long amount) {
    /**
     * Establishes a current Leader barrier and verifies one exact command before capture.
     * A lost or ambiguous submission fails the test without replaying the command.
     */
    static RebalanceSnapshotWrite capture(ClusterHarness cluster, GroupId group, int leader,
                                          CounterStateMachine machine, long amount) throws Exception {
        var source = cluster.server(leader);
        var replica = source.replica(group);
        long barrier = replica.readIndex(System.nanoTime() + TimeUnit.SECONDS.toNanos(10))
                .get(10, TimeUnit.SECONDS);
        cluster.await(() -> source.applyView(group).appliedIndex() >= barrier, Duration.ofSeconds(20));
        var command = new DefaultCommandCodec().encode(new CounterStateMachine.Add(amount));
        var entry = source.append(group, command).get(10, TimeUnit.SECONDS);
        cluster.await(() -> source.applyView(group).appliedIndex() >= entry.index(), Duration.ofSeconds(20));
        assertEquals(entry, replica.entry(entry.index()).orElseThrow());
        assertEquals(amount, machine.observedValue());
        assertEquals(List.of(amount), machine.appliedAmounts());
        source.captureSnapshot(group).get(10, TimeUnit.SECONDS);
        return new RebalanceSnapshotWrite(group, entry, amount);
    }

    /**
     * Waits only for the destination's applied index, then checks value and history once.
     */
    void verifyDestination(ClusterHarness cluster, int index, CounterStateMachine machine) {
        var destination = cluster.server(index);
        var initial = destination.applyView(group);
        System.out.println("Rebalance destination at plan completion, node=" + cluster.id(index)
                + ", writeIndex=" + entry.index() + ", writeTerm=" + entry.term()
                + ", apply=" + initial + ", value=" + machine.observedValue());
        cluster.await(() -> destination.applyView(group).appliedIndex() >= entry.index(), Duration.ofSeconds(20));
        assertEquals(amount, machine.observedValue(), () -> "before=" + initial
                + ", after=" + destination.applyView(group));
        assertEquals(List.of(amount), machine.appliedAmounts());
    }
}

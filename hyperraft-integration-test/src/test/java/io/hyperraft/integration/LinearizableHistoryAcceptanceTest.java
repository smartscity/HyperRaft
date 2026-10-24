package io.hyperraft.integration;

import io.hyperraft.client.WriteFailure;
import io.hyperraft.runtime.peer.RaftPeerCodec;
import io.hyperraft.transport.peer.MessageType;
import io.hyperraft.transport.rpc.WriteStatus;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Random;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Real RPC histories spanning reordered peer traffic, Snapshot and leader loss.
 */
@Timeout(120)
final class LinearizableHistoryAcceptanceTest {
    private static final long SEED = 0x485248495354L;

    @Test
    void seededHistoryRemainsLinearizableAcrossFaultsAndRecovery(@TempDir Path root)
            throws Exception {
        CounterHistory history = new CounterHistory();
        Random random = new Random(SEED);
        try (FaultNetwork faults = new FaultNetwork();
             RaftClusterHarness cluster = new RaftClusterHarness(root, 3, 0, faults);
             var callers = Executors.newFixedThreadPool(3)) {
            try {
                cluster.startCluster();
                int leader = cluster.awaitLeader();
                cluster.connectClient(leader);
                write(cluster, history, 1);
                AtomicBoolean delayed = new AtomicBoolean();
                AtomicBoolean dropped = new AtomicBoolean();
                var follower = cluster.nodeId((leader + 1) % 3);
                faults.delay(envelope -> envelope.target().equals(follower)
                        && envelope.message().type() == MessageType.REPLICATION
                        && !RaftPeerCodec.replication(envelope.message().payload()).entries().isEmpty()
                        && delayed.compareAndSet(false, true));
                faults.drop(envelope -> envelope.source().equals(follower)
                        && envelope.message().type() == MessageType.REPLICATION_RESULT
                        && dropped.compareAndSet(false, true));
                faults.duplicate(envelope -> envelope.message().type() == MessageType.REPLICATION
                        || envelope.message().type() == MessageType.REPLICATION_RESULT);
                for (int round = 0; round < 2; round++) {
                    long first = 1 + random.nextInt(20);
                    long second = 1 + random.nextInt(20);
                    var a = callers.submit(() -> write(cluster, history, first));
                    var b = callers.submit(() -> write(cluster, history, second));
                    var read = callers.submit(() -> read(cluster, history));
                    a.get(20, TimeUnit.SECONDS);
                    b.get(20, TimeUnit.SECONDS);
                    read.get(20, TimeUnit.SECONDS);
                }
                assertTrue(delayed.get());
                assertTrue(dropped.get());
                assertTrue(faults.duplicatedCount() > 0);
                faults.releaseDelayed();
                var capture = callers.submit(() -> cluster.captureSnapshot(leader));
                write(cluster, history, 3);
                capture.get(20, TimeUnit.SECONDS);
                read(cluster, history);
                faults.clearRules();
                for (int node = 0; node < cluster.nodeCount(); node++) {
                    if (node != leader) {
                        faults.partition(cluster.nodeId(leader), cluster.nodeId(node));
                    }
                }
                long invoked = history.invoke();
                var uncertain = cluster.writeAsync(97, Duration.ofMillis(250));
                WriteFailure failure = assertInstanceOf(WriteFailure.class,
                        assertThrows(ExecutionException.class,
                                () -> uncertain.get(5, TimeUnit.SECONDS)).getCause());
                assertEquals(WriteStatus.UNKNOWN_OUTCOME, failure.status());
                history.complete(invoked, true, 97, null);
                cluster.stopNode(leader);
                int successor = cluster.awaitNewLeader(leader);
                cluster.connectClient(successor);
                read(cluster, history);
                write(cluster, history, 5);
                faults.heal();
                cluster.startNode(leader);
                read(cluster, history);
                assertTrue(history.linearizable(), () -> "seed=" + SEED + " " + history.operations());
            } finally {
                Path evidence = Path.of("build", "audit-history");
                Files.createDirectories(evidence);
                Files.writeString(evidence.resolve("counter-history.txt"),
                        "seed=" + SEED + "\nfaults=" + faults.describe() + "\n"
                                + history.operations() + "\n");
            }
        }
    }

    private static long write(RaftClusterHarness cluster, CounterHistory history, long amount)
            throws Exception {
        long invoked = history.invoke();
        long result = cluster.write(amount);
        history.complete(invoked, true, amount, result);
        return result;
    }

    private static long read(RaftClusterHarness cluster, CounterHistory history) throws Exception {
        long invoked = history.invoke();
        long result = cluster.query();
        history.complete(invoked, false, 0, result);
        return result;
    }
}

package io.hyperraft.integration;

import static org.junit.jupiter.api.Assertions.*;

import io.hyperraft.core.leadership.ReplicaIncarnation;
import io.hyperraft.core.leadership.TransferIntent;
import io.hyperraft.core.leadership.TransferObservation;
import io.hyperraft.core.leadership.TransferPurpose;
import io.hyperraft.core.leadership.TransferReceipt;
import io.hyperraft.core.leadership.TransferRetirementProof;
import io.hyperraft.core.leadership.TransferTicket;
import io.hyperraft.runtime.replica.ReplicaTransfers;
import io.hyperraft.transport.peer.MessageType;
import java.nio.file.Path;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Exercises real Aeron and durable per-node logs through the Runtime ticket boundary.
 *
 * <p>These tests do not substitute for Control journal or HTTP/UI acceptance.
 */
class TicketedLeadershipTransferTest {
    private static final long BUDGET = Duration.ofSeconds(5).toNanos();
    private static final Duration WAIT = Duration.ofSeconds(10);
    @TempDir Path directory;

    @Test
    void transfersOnceWithDurableElectionAndCanTransferBackInNewTerm() throws Exception {
        try (var cluster = new RaftClusterHarness(directory, 3)) {
            int first = startReady(cluster);
            int second = cluster.followers().getFirst();
            var ticket = prepare(cluster, first, second);
            assertEquals(ticket.sourceIncarnation().value(),
                    cluster.server(first).replica(RaftClusterHarness.GROUP).stateSample().incarnation());
            assertThrows(Exception.class,
                    () -> get(cluster.server(first).transferLeadership(RaftClusterHarness.GROUP,
                            cluster.nodeId(second))));
            get(transfers(cluster, first).start(ticket, BUDGET));
            cluster.await(WAIT, () -> cluster.leader() == second);
            var confirmation = get(transfers(cluster, second).confirm(
                    UUID.randomUUID(), ticket.sourceTerm(), null, null, BUDGET));
            assertTrue(confirmation.fences(ticket));
            cluster.writeLocally(second, 7);
            cluster.awaitConverged(7, java.util.List.of(7L));
            assertThrows(Exception.class, () -> get(transfers(cluster, first).start(ticket, BUDGET)));

            // A retained old source slot must not block a valid higher-term target trigger.
            var back = prepare(cluster, second, first);
            get(transfers(cluster, second).start(back, BUDGET));
            cluster.await(WAIT, () -> cluster.leader() == first);
            assertTrue(get(transfers(cluster, first).confirm(
                    UUID.randomUUID(), back.sourceTerm(), null, null, BUDGET)).fences(back));
        }
    }

    @Test
    void retirementClosesDelayedTriggerBeforeAnotherAttemptWithoutStoppingWrites() throws Exception {
        try (var faults = new FaultNetwork();
             var cluster = new RaftClusterHarness(directory, 3, 0, faults)) {
            int source = startReady(cluster);
            int target = cluster.followers().getFirst();
            faults.delay(envelope -> envelope.message().type() == MessageType.TIMEOUT_NOW);
            var ticket = prepare(cluster, source, target);
            get(transfers(cluster, source).start(ticket, BUDGET));
            cluster.await(WAIT, () -> faults.delayedCount() == 1);
            UUID recovery = UUID.randomUUID();
            var sourceReceipt = get(transfers(cluster, source).retireSource(
                    ticket, recovery, UUID.randomUUID()));
            var targetReceipt = get(transfers(cluster, target).retireTarget(
                    ticket, recovery, UUID.randomUUID()));
            assertEquals(TransferReceipt.Kind.SOURCE_CLOSED_TRIGGER_POSSIBLE, sourceReceipt.kind());
            assertEquals(TransferReceipt.Kind.TARGET_CLOSED_NOT_CONSUMED, targetReceipt.kind());
            get(transfers(cluster, source).install(new TransferRetirementProof(
                    ticket, sourceReceipt, targetReceipt, null)));
            long term = cluster.nodeView(source).currentTerm();
            faults.clearRules();
            faults.releaseDelayed();
            cluster.writeLocally(source, 5);
            cluster.awaitConverged(5, java.util.List.of(5L));
            assertEquals(term, cluster.nodeView(target).currentTerm());
            assertEquals(TransferObservation.Phase.TARGET_RETIRED,
                    get(transfers(cluster, target).inspect(ticket)).phase());
            var next = prepare(cluster, source, target);
            get(transfers(cluster, source).start(next, BUDGET));
            cluster.await(WAIT, () -> cluster.leader() == target);
            assertEquals(1, faults.releasedCount());
        }
    }

    @Test
    void explicitRecoveryFencesUnreachableTargetAndDoesNotReplayRecovery() throws Exception {
        try (var faults = new FaultNetwork();
             var cluster = new RaftClusterHarness(directory, 3, 0, faults)) {
            int source = startReady(cluster);
            int target = cluster.followers().getFirst();
            faults.delay(envelope -> envelope.message().type() == MessageType.TIMEOUT_NOW);
            var ticket = prepare(cluster, source, target);
            get(transfers(cluster, source).start(ticket, BUDGET));
            cluster.await(WAIT, () -> faults.delayedCount() == 1);
            cluster.stopNode(target);
            get(transfers(cluster, source).retireSource(ticket, UUID.randomUUID(), UUID.randomUUID()));
            var recovery = get(transfers(cluster, source).prepareRevalidation(
                    ticket, UUID.randomUUID(), BUDGET));
            assertEquals(TransferPurpose.REVALIDATE_TERM, recovery.purpose());
            get(transfers(cluster, source).revalidate(recovery, BUDGET));
            int current = ready(cluster);
            var evidence = get(transfers(cluster, current).confirm(
                    UUID.randomUUID(), ticket.sourceTerm(), null, null, BUDGET));
            assertTrue(evidence.fences(ticket));
            assertTrue(evidence.fences(recovery));
            long term = evidence.term();
            assertThrows(Exception.class,
                    () -> get(transfers(cluster, source).revalidate(recovery, BUDGET)));
            cluster.writeLocally(current, 3);
            assertEquals(term, cluster.nodeView(current).currentTerm());
            faults.clearRules();
            cluster.startNode(target);
            faults.releaseDelayed();
            cluster.awaitConverged(3, java.util.List.of(3L));
            assertEquals(term, cluster.nodeView(target).currentTerm());
        }
    }

    @Test
    void sourceRetirementBeforeStartAndRestartNeverReusesTheOldLifetime() throws Exception {
        try (var cluster = new RaftClusterHarness(directory, 3)) {
            int source = startReady(cluster);
            int target = cluster.followers().getFirst();
            var ticket = prepare(cluster, source, target);
            var receipt = get(transfers(cluster, source).retireSource(
                    ticket, UUID.randomUUID(), UUID.randomUUID()));
            assertEquals(TransferReceipt.Kind.SOURCE_CLOSED_NO_TRIGGER, receipt.kind());
            assertThrows(Exception.class, () -> get(transfers(cluster, source).start(ticket, BUDGET)));
            var oldRuntime = cluster.server(source).replica(RaftClusterHarness.GROUP);
            cluster.restartNode(source);
            ready(cluster);
            assertNotEquals(ticket.sourceIncarnation().value(),
                    cluster.server(source).replica(RaftClusterHarness.GROUP).stateSample().incarnation());
            assertEquals(TransferReceipt.Kind.SOURCE_INSTANCE_CHANGED,
                    get(transfers(cluster, source).retireSource(
                            ticket, UUID.randomUUID(), UUID.randomUUID())).kind());
            assertThrows(Exception.class, () -> get(oldRuntime.transfers().start(ticket, BUDGET)));
            assertThrows(Exception.class, () -> get(transfers(cluster, source).start(ticket, BUDGET)));
        }
    }

    /**
     * Establishes the initial term on all voters before requesting the first
     * quorum proof. Recovery still confirms with the remaining majority.
     */
    private static int startReady(RaftClusterHarness cluster) throws Exception {
        cluster.startCluster();
        cluster.await(WAIT, () -> ElectionPrefix.converged(cluster.groupView(), cluster.nodeCount()));
        return ready(cluster);
    }

    private static int ready(RaftClusterHarness cluster) throws Exception {
        int leader = cluster.awaitCommittedLeader();
        get(transfers(cluster, leader).confirm(UUID.randomUUID(), 0, null, null, BUDGET));
        return leader;
    }

    private static TransferTicket prepare(RaftClusterHarness cluster, int source, int target)
            throws Exception {
        var targetState = cluster.server(target).replica(RaftClusterHarness.GROUP).stateSample();
        var intent = new TransferIntent(UUID.randomUUID(), cluster.nodeId(target),
                new ReplicaIncarnation(targetState.incarnation()),
                TransferIntent.digest(ClusterHarness.CLUSTER, RaftClusterHarness.GROUP,
                        cluster.nodeId(target), TransferPurpose.TRANSFER), TransferPurpose.TRANSFER, null);
        return get(transfers(cluster, source).prepare(intent, BUDGET));
    }

    private static ReplicaTransfers transfers(RaftClusterHarness cluster, int node) {
        return cluster.server(node).replica(RaftClusterHarness.GROUP).transfers();
    }

    private static <T> T get(CompletableFuture<T> future) throws Exception {
        return future.get(10, TimeUnit.SECONDS);
    }
}

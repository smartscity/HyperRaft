package io.hyperraft.runtime.replica.readindex;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.membership.model.GroupMembership;
import io.hyperraft.core.membership.model.GroupMembershipConfig;
import io.hyperraft.core.protocol.ReplicationResult;
import io.hyperraft.runtime.config.ReadSettings;
import io.hyperraft.observability.metric.NodeQueueObservation;
import io.hyperraft.observability.metric.PrometheusObservationRegistry;
import io.hyperraft.observability.metric.ReadIndexObservation;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicLong;

final class ReadIndexCoordinatorTest {
    private static final NodeId A = new NodeId("a");
    private static final NodeId B = new NodeId("b");
    private static final NodeId C = new NodeId("c");
    private static final NodeId D = new NodeId("d");
    private static final NodeId E = new NodeId("e");

    @Test
    void deadlineTracksOpenSealingQueuedExpiryAndActiveExpiry() {
        var index = new ReadIndexCoordinator(A,
                GroupMembership.bootstrap(GroupMembershipConfig.voters(Set.of(A, B))),
                new ReadSettings(2, Duration.ofNanos(10), 10, Duration.ofSeconds(1), Duration.ofSeconds(1)),
                new AtomicLong()::incrementAndGet, (peer, id, term, commit) -> {});
        assertEquals(Long.MAX_VALUE, index.nextDeadlineNanos());
        index.admit(1, true, 100, new CompletableFuture<>(), 0);
        assertEquals(10, index.nextDeadlineNanos());
        index.tick(10, 1, true, false, 0);
        assertEquals(100, index.nextDeadlineNanos(), "sealed but barrier-blocked work keeps its expiry");
        index.tick(11, 1, true, true, 1);
        index.admit(1, true, 80, new CompletableFuture<>(), 20);
        assertEquals(30, index.nextDeadlineNanos());
        index.tick(30, 1, true, true, 1);
        assertEquals(80, index.nextDeadlineNanos(), "queued expiry precedes active expiry");
        index.tick(80, 1, true, true, 1);
        assertEquals(100, index.nextDeadlineNanos());
        index.tick(100, 1, true, true, 1);
        assertEquals(Long.MAX_VALUE, index.nextDeadlineNanos());
    }

    @Test
    void oneRoundCompletesHundredReadsAtCapturedBarrier() {
        List<Sent> sent = new ArrayList<>();
        ReadIndexCoordinator index = coordinator(3, 100, sent);
        List<CompletableFuture<Long>> reads = new ArrayList<>();
        for (int i = 0; i < 100; i++) {
            CompletableFuture<Long> read = new CompletableFuture<>();
            reads.add(read);
            index.admit(4, true, 10_000_000_000L, read, 1_000_000L);
        }
        index.tick(1_000_001L, 4, true, true, 12);
        assertEquals(2, sent.size());
        assertTrue(
                index.onReplicationResult(
                        sent.getFirst().peer(),
                        sent.getFirst().requestId(),
                        new ReplicationResult(4, true, 0, 0),
                        4,
                        14));
        assertTrue(reads.stream().allMatch(read -> read.join() == 14));
    }

    @Test
    void staleDuplicateAndWrongTermResponsesNeverFormQuorum() {
        List<Sent> sent = new ArrayList<>();
        ReadIndexCoordinator index = coordinator(5, 2, sent);
        CompletableFuture<Long> read = new CompletableFuture<>();
        index.admit(7, true, 10_000_000_000L, read, 1_000_000L);
        index.tick(2_000_000L, 7, true, true, 8);
        Sent first = sent.getFirst();
        Sent second = sent.get(1);
        assertFalse(
                index.onReplicationResult(
                        B, first.requestId() + 999, new ReplicationResult(7, true, 0, 0), 7, 8));
        assertFalse(
                index.onReplicationResult(
                        first.peer(),
                        first.requestId(),
                        new ReplicationResult(6, true, 0, 0),
                        7,
                        8));
        assertTrue(
                index.onReplicationResult(
                        first.peer(),
                        first.requestId(),
                        new ReplicationResult(7, true, 0, 0),
                        7,
                        8));
        assertTrue(
                index.onReplicationResult(
                        first.peer(),
                        first.requestId(),
                        new ReplicationResult(7, true, 0, 0),
                        7,
                        8));
        assertFalse(read.isDone());
        assertTrue(
                index.onReplicationResult(
                        second.peer(),
                        second.requestId(),
                        new ReplicationResult(7, true, 0, 0),
                        7,
                        9));
        assertEquals(9, read.join());
    }

    @Test
    void termChangeAndDeadlineFailPendingReads() {
        List<Sent> sent = new ArrayList<>();
        ReadIndexCoordinator index = coordinator(3, 2, sent);
        CompletableFuture<Long> expired = new CompletableFuture<>();
        index.admit(2, true, 2_000_000L, expired, 1_000_000L);
        index.tick(2_000_000L, 2, true, true, 1);
        assertTrue(expired.isCompletedExceptionally());

        CompletableFuture<Long> changed = new CompletableFuture<>();
        index.admit(2, true, 10_000_000_000L, changed, 3_000_000L);
        index.tick(4_000_000L, 3, false, false, 1);
        assertTrue(changed.isCompletedExceptionally());
    }

    @Test
    void batchSizeBoundsEachRoundAndQueuesTheRemainder() {
        List<Sent> sent = new ArrayList<>();
        ReadIndexCoordinator index = coordinator(3, 2, sent);
        List<CompletableFuture<Long>> reads = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            CompletableFuture<Long> read = new CompletableFuture<>();
            reads.add(read);
            index.admit(2, true, 10_000_000_000L, read, 1_000_000L);
        }
        index.tick(2_000_000L, 2, true, true, 7);
        assertEquals(2, sent.size());
        for (int batch = 0; batch < 3; batch++) {
            Sent confirmation = sent.get(batch * 2);
            index.onReplicationResult(
                    confirmation.peer(),
                    confirmation.requestId(),
                    new ReplicationResult(2, true, 0, 0),
                    2,
                    7 + batch);
            index.tick(2_000_001L + batch, 2, true, true, 7 + batch);
        }
        assertEquals(6, sent.size());
        assertTrue(reads.stream().allMatch(CompletableFuture::isDone));
    }

    @Test
    void batchDelayFlushesAnUnderfilledBatch() {
        List<Sent> sent = new ArrayList<>();
        ReadIndexCoordinator index = coordinator(3, 100, sent);
        CompletableFuture<Long> read = new CompletableFuture<>();
        index.admit(2, true, 10_000_000_000L, read, 1_000_000L);
        index.tick(1_100_000L, 2, true, true, 4);
        assertTrue(sent.isEmpty());
        index.tick(1_250_000L, 2, true, true, 4);
        assertEquals(2, sent.size());
        Sent confirmation = sent.getFirst();
        index.onReplicationResult(
                confirmation.peer(),
                confirmation.requestId(),
                new ReplicationResult(2, true, 0, 0),
                2,
                4);
        assertEquals(4, read.join());
    }

    @Test
    void invalidationReleasesAllBatchCapacityForTheNextTerm() {
        List<Sent> sent = new ArrayList<>();
        ReadIndexCoordinator index = coordinator(3, 2, sent);
        List<CompletableFuture<Long>> pending = new ArrayList<>();
        for (int i = 0; i < 256; i++) {
            CompletableFuture<Long> result = new CompletableFuture<>();
            pending.add(result);
            index.admit(2, true, 10_000_000L, result, 1L);
        }
        CompletableFuture<Long> rejected = new CompletableFuture<>();
        index.admit(2, true, 10_000_000L, rejected, 1L);
        assertTrue(rejected.isCompletedExceptionally());
        index.tick(2L, 2, true, true, 7);
        index.invalidate(io.hyperraft.runtime.failure.RuntimeFailure.Reason.LEADERSHIP_CHANGED);
        assertTrue(pending.stream().allMatch(CompletableFuture::isCompletedExceptionally));
        sent.clear();
        CompletableFuture<Long> next = new CompletableFuture<>();
        index.admit(3, true, 10_000_000L, next, 3L);
        index.tick(1_000_000L, 3, true, true, 8);
        Sent reply = sent.getFirst();
        assertTrue(
                index.onReplicationResult(
                        reply.peer(),
                        reply.requestId(),
                        new ReplicationResult(3, true, 0, 0),
                        3,
                        8));
        assertEquals(8, next.join());
    }

    @Test
    void cancelledActiveBatchDoesNotBlockAQueuedRound() {
        List<Sent> sent = new ArrayList<>();
        ReadIndexCoordinator index = coordinator(3, 1, sent);
        CompletableFuture<Long> cancelled = new CompletableFuture<>();
        CompletableFuture<Long> remaining = new CompletableFuture<>();
        index.admit(2, true, 10_000_000L, cancelled, 1L);
        index.admit(2, true, 10_000_000L, remaining, 1L);
        index.tick(2L, 2, true, true, 7);
        Sent stale = sent.getFirst();
        cancelled.cancel(false);
        index.tick(3L, 2, true, true, 7);
        assertFalse(
                index.onReplicationResult(
                        stale.peer(),
                        stale.requestId(),
                        new ReplicationResult(2, true, 0, 0),
                        2,
                        7));
        Sent current = sent.get(2);
        assertTrue(
                index.onReplicationResult(
                        current.peer(),
                        current.requestId(),
                        new ReplicationResult(2, true, 0, 0),
                        2,
                        7));
        assertEquals(7, remaining.join());
    }

    @Test
    void batchQueueObservationFollowsAdmissionRejectionAndInvalidation() {
        try (PrometheusObservationRegistry registry =
                     new PrometheusObservationRegistry("c", "n", false)) {
            var queue = NodeQueueObservation.bind(registry).readBatch(2);
            var membership = GroupMembership.bootstrap(GroupMembershipConfig.voters(Set.of(A)));
            var settings = new ReadSettings(2, Duration.ofNanos(250_000), 2,
                    Duration.ofSeconds(5), Duration.ofMillis(100));
            var index = new ReadIndexCoordinator(A, () -> membership, settings,
                    new AtomicLong()::incrementAndGet, (peer, id, term, commit) -> {},
                    ReadIndexObservation.disabled(), queue);
            index.admit(2, true, 10_000_000L, new CompletableFuture<>(), 1L);
            index.admit(2, true, 10_000_000L, new CompletableFuture<>(), 1L);
            CompletableFuture<Long> rejected = new CompletableFuture<>();
            index.admit(2, true, 10_000_000L, rejected, 1L);
            assertTrue(rejected.isCompletedExceptionally());
            index.invalidate(io.hyperraft.runtime.failure.RuntimeFailure.Reason.LEADERSHIP_CHANGED);
            String scrape = registry.scrape();
            assertTrue(scrape.contains("hyperraft_runtime_queue_depth{cluster_id=\"c\",node_id=\"n\",queue=\"read_batch\"} 0.0"));
            assertTrue(scrape.contains("hyperraft_runtime_queue_high_watermark{cluster_id=\"c\",node_id=\"n\",queue=\"read_batch\"} 2.0"));
            assertTrue(scrape.contains("hyperraft_runtime_queue_rejections_total{cluster_id=\"c\",node_id=\"n\",queue=\"read_batch\"} 1.0"));
            queue.close();
        }
    }

    private static ReadIndexCoordinator coordinator(int voters, int batchSize, List<Sent> sent) {
        List<NodeId> nodes = List.of(A, B, C, D, E).subList(0, voters);
        Set<NodeId> members =
                nodes.stream()
                        .collect(java.util.stream.Collectors.toSet());
        AtomicLong ids = new AtomicLong();
        ReadSettings settings =
                new ReadSettings(
                        batchSize,
                        Duration.ofNanos(250_000),
                        256,
                        Duration.ofSeconds(5),
                        Duration.ofMillis(100));
        return new ReadIndexCoordinator(
                A,
                GroupMembership.bootstrap(GroupMembershipConfig.voters(members)),
                settings,
                ids::incrementAndGet,
                (peer, requestId, term, commitIndex) -> sent.add(new Sent(peer, requestId)));
    }

    private record Sent(NodeId peer, long requestId) {}
}

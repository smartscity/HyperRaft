package io.hyperraft.runtime.replica.readindex;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.membership.model.GroupMembership;
import io.hyperraft.core.membership.model.GroupMembershipConfig;
import io.hyperraft.core.membership.model.JointMembership;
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
import java.util.concurrent.atomic.AtomicReference;

final class ReadIndexCoordinatorTest {
    private static final NodeId A = new NodeId("a");
    private static final NodeId B = new NodeId("b");
    private static final NodeId C = new NodeId("c");
    private static final NodeId D = new NodeId("d");
    private static final NodeId E = new NodeId("e");

    @Test
    void lostAndRejectedProbesRetryOnlyMissingVotersWithoutReopeningTheBatch() {
        List<Sent> sent = new ArrayList<>();
        var index = coordinator(5, 1, sent);
        var first = new CompletableFuture<Long>();
        var later = new CompletableFuture<Long>();
        index.admit(7, true, 5_000_000_000L, first, 0);
        index.tick(1, 7, true, true, 8);
        index.admit(7, true, 5_000_000_000L, later, 2);
        var granted = sent.getFirst();
        var rejected = sent.get(1);
        assertTrue(index.onReplicationResult(granted.peer(), granted.requestId(),
                new ReplicationResult(7, true, 8, 0), 7, 8));
        assertTrue(index.onReplicationResult(rejected.peer(), rejected.requestId(),
                new ReplicationResult(7, false, 0, 6), 7, 8));
        assertFalse(index.tick(100_000_000L, 7, true, true, 9));
        assertEquals(4, sent.size());
        assertTrue(index.tick(100_000_001L, 7, true, true, 9));
        assertEquals(7, sent.size());
        assertFalse(index.tick(100_000_002L, 7, true, true, 9));
        var retries = sent.subList(4, 7);
        assertTrue(retries.stream().noneMatch(probe -> probe.peer().equals(granted.peer())));
        assertFalse(index.onReplicationResult(rejected.peer(), rejected.requestId(),
                new ReplicationResult(7, true, 8, 0), 7, 9));
        var retried = retries.stream().filter(probe -> probe.peer().equals(rejected.peer()))
                .findFirst().orElseThrow();
        assertTrue(index.onReplicationResult(retried.peer(), retried.requestId(),
                new ReplicationResult(7, true, 9, 0), 7, 10));
        assertEquals(10, first.join());
        assertFalse(later.isDone());
        index.tick(100_000_003L, 7, true, true, 10);
        assertEquals(11, sent.size());
        assertFalse(index.onReplicationResult(retried.peer(), retried.requestId(),
                new ReplicationResult(7, true, 9, 0), 7, 10));
        assertFalse(later.isDone());
    }

    @Test
    void slowConfirmationSurvivesOngoingCommitsButRejectedPrefixIsReplaced() {
        var settings = new ReadSettings(1, Duration.ofNanos(1), 2,
                Duration.ofSeconds(1), Duration.ofMillis(10));
        var membership = GroupMembership.bootstrap(GroupMembershipConfig.voters(Set.of(A, B, C)));
        record Heartbeat(NodeId peer, long id, long term, long committed) {}
        List<Heartbeat> heartbeats = new ArrayList<>();
        var index = new ReadIndexCoordinator(A, membership, settings, new AtomicLong()::incrementAndGet,
                (peer, id, term, commit) -> heartbeats.add(new Heartbeat(peer, id, term, commit)));
        var read = new CompletableFuture<Long>();
        index.admit(7, true, 1_000_000_000L, read, 0);
        index.tick(1, 7, true, true, 12);
        var delayed = heartbeats.getFirst();
        var rejected = heartbeats.getLast();
        assertTrue(index.onReplicationResult(rejected.peer(), rejected.id(),
                new ReplicationResult(7, false, 0, 14), 7, 13));
        index.tick(100_000_001L, 7, true, true, 13);
        assertEquals(4, heartbeats.size());
        var retried = heartbeats.subList(2, 4);
        assertTrue(retried.contains(delayed));
        assertTrue(retried.stream().anyMatch(heartbeat -> heartbeat.peer().equals(rejected.peer())
                && heartbeat.id() != rejected.id() && heartbeat.committed() == 13));
        index.tick(200_000_001L, 7, true, true, 14);
        assertTrue(index.onReplicationResult(delayed.peer(), delayed.id(),
                new ReplicationResult(7, true, 12, 0), 7, 14));
        assertEquals(14, read.join());
    }

    @Test
    void retriesRespectCurrentTermCommitExpiryAndCancellation() {
        List<Sent> sent = new ArrayList<>();
        var index = coordinator(3, 1, sent);
        var expires = new CompletableFuture<Long>();
        index.admit(3, true, 300_000_000L, expires, 0);
        assertFalse(index.tick(1, 3, true, false, 0));
        assertTrue(sent.isEmpty());
        index.tick(2, 3, true, true, 1);
        assertEquals(2, sent.size());
        assertFalse(index.tick(100_000_002L, 3, true, false, 1));
        assertTrue(index.tick(100_000_003L, 3, true, true, 1));
        assertEquals(4, sent.size());
        index.tick(300_000_000L, 3, true, true, 1);
        assertTrue(expires.isCompletedExceptionally());
        assertEquals(4, sent.size());
        var cancelled = new CompletableFuture<Long>();
        index.admit(3, true, 1_000_000_000L, cancelled, 300_000_001L);
        index.tick(300_000_002L, 3, true, true, 1);
        cancelled.cancel(false);
        index.tick(600_000_000L, 3, true, true, 1);
        assertEquals(6, sent.size());
    }

    @Test
    void jointConfirmationRetainsBothMajoritiesAndInvalidatesWhenConfigurationChanges() {
        var old = GroupMembershipConfig.voters(Set.of(A, B, C));
        var next = GroupMembershipConfig.voters(Set.of(A, D, E));
        var membership = new AtomicReference<>(new GroupMembership(new JointMembership(old, next), 3));
        List<Sent> sent = new ArrayList<>();
        var settings = new ReadSettings(1, Duration.ofNanos(1), 2,
                Duration.ofSeconds(1), Duration.ofMillis(10));
        var index = new ReadIndexCoordinator(A, membership::get, settings, new AtomicLong()::incrementAndGet,
                (peer, id, term, commit) -> sent.add(new Sent(peer, id)));
        var read = new CompletableFuture<Long>();
        index.admit(7, true, 1_000_000_000L, read, 0);
        index.tick(1, 7, true, true, 3);
        var oldPeer = sent.stream().filter(probe -> probe.peer().equals(B)).findFirst().orElseThrow();
        assertTrue(index.onReplicationResult(B, oldPeer.requestId(),
                new ReplicationResult(7, true, 3, 0), 7, 3));
        index.tick(100_000_001L, 7, true, true, 3);
        assertEquals(7, sent.size());
        assertFalse(read.isDone());
        var newPeer = sent.subList(4, 7).stream().filter(probe -> probe.peer().equals(D)).findFirst().orElseThrow();
        membership.set(GroupMembership.bootstrap(next));
        assertFalse(index.onReplicationResult(D, newPeer.requestId(),
                new ReplicationResult(7, true, 3, 0), 7, 3));
        index.tick(400_000_000L, 7, true, true, 3);
        assertTrue(read.isCompletedExceptionally());
        assertEquals(7, sent.size());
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

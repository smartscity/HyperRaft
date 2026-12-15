package io.hyperraft.integration;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.core.log.LogEntryKind;
import io.hyperraft.runtime.config.ElectionConfig;
import io.hyperraft.runtime.replica.ReplicaView;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LogReplicationIntegrationTest {
    private static final GroupId GROUP = ClusterHarness.GROUP;
    private static final GroupId A = new GroupId("group-a");
    private static final GroupId B = new GroupId("group-b");
    private static final Duration WAIT = Duration.ofSeconds(15);
    private static final ElectionConfig TIMING = new ElectionConfig(
            Duration.ofMillis(350), Duration.ofMillis(700), Duration.ofMillis(80));

    @Test
    void singleEntryReplicatesAndCommitReachesFollowers(@TempDir Path temporary)
            throws Exception {
        try (ClusterHarness cluster = new ClusterHarness(temporary, 3, TIMING)) {
            cluster.startAll();
            var start = ElectionPrefix.await(cluster, GROUP, WAIT);
            int leader = start.leader();
            long first = start.after(1);
            LogEntry entry = append(cluster, leader, GROUP, "one");
            assertEquals(first, entry.index());
            cluster.await(() -> cluster.server(leader).view().commitIndex() == first
                    && cluster.activeViews().stream().filter(view ->
                            cluster.server(index(view)).replica().entry(first).isPresent())
                            .count() >= 2, WAIT);
            cluster.await(() -> cluster.activeViews().stream()
                    .allMatch(view -> view.commitIndex() == first), WAIT);
            assertEquals(LogEntryKind.NO_OP,
                    cluster.server(leader).replica().entry(start.index()).orElseThrow().kind());
            assertEquals(entry, cluster.server(leader).replica().entry(first).orElseThrow());
        }
    }

    @Test
    void multipleEntriesConvergeToIdenticalLogs(@TempDir Path temporary) throws Exception {
        try (ClusterHarness cluster = new ClusterHarness(temporary, 3, TIMING)) {
            cluster.startAll();
            var start = ElectionPrefix.await(cluster, GROUP, WAIT);
            int leader = start.leader();
            for (int index = 1; index <= 12; index++) {
                assertEquals(start.after(index), append(cluster, leader, GROUP,
                        "entry-" + index).index());
            }
            cluster.await(() -> allHave(cluster, GROUP, 3, start.after(12)), WAIT);
            assertSameLogs(cluster, GROUP, 3, start.after(12));
        }
    }

    @Test
    void loneLeaderAppendsLocallyWithoutCommit(@TempDir Path temporary) throws Exception {
        try (ClusterHarness cluster = new ClusterHarness(temporary, 3, TIMING)) {
            cluster.startAll();
            var start = ElectionPrefix.await(cluster, GROUP, WAIT);
            int leader = start.leader();
            for (int index = 0; index < 3; index++) {
                if (index != leader) {
                    cluster.stop(index);
                }
            }
            var entry = append(cluster, leader, GROUP, "uncommitted");
            assertEquals(start.after(1), entry.index());
            assertEquals(start.after(1), cluster.server(leader).view().lastLogIndex());
            long end = System.nanoTime() + Duration.ofMillis(800).toNanos();
            while (System.nanoTime() < end) {
                assertEquals(start.index(), cluster.server(leader).view().commitIndex());
                LockSupport.parkNanos(Duration.ofMillis(20).toNanos());
            }
        }
    }

    @Test
    void disconnectedFollowerCatchesUpFromMissingEntries(@TempDir Path temporary)
            throws Exception {
        try (ClusterHarness cluster = new ClusterHarness(temporary, 3, TIMING)) {
            cluster.startAll();
            var start = ElectionPrefix.await(cluster, GROUP, WAIT);
            int leader = start.leader();
            long last = start.after(8);
            int disconnected = (leader + 1) % 3;
            cluster.stop(disconnected);
            for (int index = 1; index <= 8; index++) {
                append(cluster, leader, GROUP, "catchup-" + index);
            }
            cluster.await(() -> cluster.server(leader).view().commitIndex() == last, WAIT);
            cluster.start(disconnected);
            cluster.await(() -> allHave(cluster, GROUP, 3, last), WAIT);
            assertSameLogs(cluster, GROUP, 3, last);
            cluster.await(() -> {
                int currentLeader = cluster.leaderIndex();
                return currentLeader >= 0 && (currentLeader == disconnected
                        || (cluster.server(currentLeader).replica()
                                .progress(cluster.id(disconnected)) != null
                            && cluster.server(currentLeader).replica()
                                .progress(cluster.id(disconnected)).matchIndex() == last));
            }, WAIT);
            int currentLeader = cluster.leaderIndex();
            if (currentLeader != disconnected) {
                assertEquals(last + 1, cluster.server(currentLeader).replica()
                        .progress(cluster.id(disconnected)).nextIndex());
            }
        }
    }

    @Test
    void conflictingSuffixRejectsBacktracksAndRepairs(@TempDir Path temporary)
            throws Exception {
        try (ClusterHarness cluster = new ClusterHarness(temporary, 5, TIMING)) {
            cluster.startAll();
            var start = ElectionPrefix.await(cluster, GROUP, WAIT);
            int leader = start.leader();
            var prefix = append(cluster, leader, GROUP, "committed-prefix");
            assertEquals(start.after(1), prefix.index());
            cluster.await(() -> cluster.activeViews().stream()
                    .allMatch(view -> view.commitIndex() == prefix.index()), WAIT);
            int target = (leader + 1) % 5;
            List<Integer> stopped = new ArrayList<>();
            for (int index = 0; index < 5; index++) {
                if (index != leader && index != target) {
                    cluster.stop(index);
                    stopped.add(index);
                }
            }
            LogEntry divergent = append(cluster, leader, GROUP, "old-uncommitted");
            cluster.await(() -> cluster.server(leader).replica()
                    .progress(cluster.id(target)).matchIndex() == start.after(2), WAIT);
            assertEquals(prefix.index(), cluster.server(leader).view().commitIndex());
            assertEquals(start.after(2), divergent.index());
            assertEquals(divergent, cluster.server(target).replica().entry(divergent.index()).orElseThrow());
            cluster.stop(leader);
            cluster.stop(target);
            for (int index : stopped) {
                cluster.start(index);
            }
            cluster.await(() -> cluster.leaderIndex() >= 0, WAIT);
            int newLeader = cluster.leaderIndex();
            LogEntry expected = append(cluster, newLeader, GROUP, "new-suffix");
            assertEquals(start.after(3), expected.index());
            assertTrue(expected.term() > divergent.term());
            cluster.await(() -> cluster.server(newLeader).view().commitIndex() == expected.index(), WAIT);
            cluster.stop(newLeader);
            cluster.start(leader);
            cluster.await(() -> {
                int current = cluster.leaderIndex();
                return current >= 0 && current != newLeader;
            }, WAIT);
            cluster.start(target);
            cluster.await(() -> expected.equals(cluster.server(target).replica()
                    .entry(expected.index()).orElse(null)), WAIT);
            cluster.start(newLeader);
            cluster.await(() -> allHave(cluster, GROUP, 5, start.after(4)), WAIT);
            assertSameLogs(cluster, GROUP, 5, start.after(4));
        }
    }

    @Test
    void failoverRetainsCommittedLogAndContinuesAppending(@TempDir Path temporary)
            throws Exception {
        try (ClusterHarness cluster = new ClusterHarness(temporary, 3, TIMING)) {
            cluster.startAll();
            var start = ElectionPrefix.await(cluster, GROUP, WAIT);
            int oldLeader = start.leader();
            for (int index = 1; index <= 3; index++) {
                append(cluster, oldLeader, GROUP, "before-" + index);
            }
            cluster.await(() -> allHave(cluster, GROUP, 3, start.after(3)), WAIT);
            cluster.stop(oldLeader);
            cluster.await(() -> {
                int current = cluster.leaderIndex();
                return current >= 0 && current != oldLeader
                        && cluster.server(current).view().lastLogIndex() == start.after(4);
            }, WAIT);
            int newLeader = cluster.leaderIndex();
            var after = append(cluster, newLeader, GROUP, "after-failover");
            assertEquals(start.after(5), after.index());
            cluster.await(() -> cluster.server(newLeader).view().commitIndex() == after.index(), WAIT);
            cluster.start(oldLeader);
            cluster.await(() -> allHave(cluster, GROUP, 3, after.index()), WAIT);
            assertSameLogs(cluster, GROUP, 3, after.index());
        }
    }

    @Test
    void isolatedUncommittedEntryIsOverwrittenAfterFailover(@TempDir Path temporary)
            throws Exception {
        try (ClusterHarness cluster = new ClusterHarness(temporary, 3, TIMING)) {
            cluster.startAll();
            var start = ElectionPrefix.await(cluster, GROUP, WAIT);
            int oldLeader = start.leader();
            for (int index = 0; index < 3; index++) {
                if (index != oldLeader) {
                    cluster.stop(index);
                }
            }
            LogEntry old = append(cluster, oldLeader, GROUP, "orphan");
            assertEquals(start.after(1), old.index());
            assertEquals(start.index(), cluster.server(oldLeader).view().commitIndex());
            cluster.stop(oldLeader);
            for (int index = 0; index < 3; index++) {
                if (index != oldLeader) {
                    cluster.start(index);
                }
            }
            cluster.await(() -> cluster.leaderIndex() >= 0, WAIT);
            int newLeader = cluster.leaderIndex();
            LogEntry replacement = append(cluster, newLeader, GROUP, "replacement");
            assertEquals(start.after(2), replacement.index());
            assertTrue(replacement.term() > old.term());
            cluster.await(() -> cluster.server(newLeader).view().commitIndex() == replacement.index(), WAIT);
            cluster.start(oldLeader);
            cluster.await(() -> allHave(cluster, GROUP, 3, replacement.index()), WAIT);
            assertSameLogs(cluster, GROUP, 3, replacement.index());
            assertArrayEquals(bytes("replacement"), cluster.server(oldLeader)
                    .replica().entry(replacement.index()).orElseThrow().payload());
            assertEquals(LogEntryKind.NO_OP,
                    cluster.server(oldLeader).replica().entry(old.index()).orElseThrow().kind());
            assertFalse(old.equals(cluster.server(oldLeader).replica().entry(old.index()).orElseThrow()));
        }
    }

    @Test
    void twoGroupsKeepLogsCommitsAndProgressSeparate(@TempDir Path temporary)
            throws Exception {
        try (ClusterHarness cluster = new ClusterHarness(temporary, 3, TIMING,
                List.of(A, B))) {
            cluster.startAll();
            cluster.await(() -> ElectionPrefix.converged(cluster, A)
                    && ElectionPrefix.converged(cluster, B), WAIT);
            var first = ElectionPrefix.await(cluster, A, WAIT);
            var second = ElectionPrefix.await(cluster, B, WAIT);
            var writtenA = append(cluster, first.leader(), A, "account-a");
            assertEquals(first.after(1), writtenA.index());
            cluster.await(() -> allHave(cluster, A, 3, writtenA.index()), WAIT);
            for (int index = 0; index < 3; index++) {
                assertEquals(second.index(), cluster.server(index).view(B).lastLogIndex());
                assertEquals(second.index(), cluster.server(index).view(B).commitIndex());
            }
            var writtenB = append(cluster, second.leader(), B, "account-b");
            assertEquals(second.after(1), writtenB.index());
            cluster.await(() -> allHave(cluster, B, 3, writtenB.index()), WAIT);
            for (int index = 0; index < 3; index++) {
                assertArrayEquals(bytes("account-a"), cluster.server(index)
                        .replica(A).entry(writtenA.index()).orElseThrow().payload());
                assertArrayEquals(bytes("account-b"), cluster.server(index)
                        .replica(B).entry(writtenB.index()).orElseThrow().payload());
            }
            awaitMatched(cluster, first.leader(), A, writtenA.index());
            awaitMatched(cluster, second.leader(), B, writtenB.index());
        }
    }

    @Test
    void anotherElectionBeforeTheFirstWriteAddsOnlyNoOps(@TempDir Path temporary) throws Exception {
        try (var cluster = new ClusterHarness(temporary, 3, TIMING)) {
            cluster.startAll();
            var original = ElectionPrefix.await(cluster, GROUP, WAIT);
            cluster.stop(original.leader());
            cluster.await(() -> cluster.leaderIndex() >= 0, WAIT);
            cluster.start(original.leader());
            var elected = ElectionPrefix.await(cluster, GROUP, WAIT);
            assertTrue(elected.index() > original.index());
            var entry = append(cluster, elected.leader(), GROUP, "first");
            assertEquals(elected.after(1), entry.index());
            cluster.await(() -> allHave(cluster, GROUP, 3, entry.index()), WAIT);
            assertSameLogs(cluster, GROUP, 3, entry.index());
        }
    }

    /**
     * A Follower can publish its commit before the Leader processes the ACK.
     * Check every peer against the original Leader and the exact written index.
     */
    private static void awaitMatched(ClusterHarness cluster, int leader, GroupId group, long expected) {
        var replica = cluster.server(leader).replica(group);
        cluster.await(() -> {
            for (int node = 0; node < cluster.size(); node++) {
                if (node == leader) {
                    continue;
                }
                var progress = replica.progress(cluster.id(node));
                if (progress == null || progress.matchIndex() != expected) {
                    return false;
                }
            }
            return true;
        }, WAIT);
    }

    private static LogEntry append(ClusterHarness cluster, int leader, GroupId group,
                                   String payload) throws Exception {
        return cluster.server(leader).append(group, bytes(payload)).get(5, TimeUnit.SECONDS);
    }

    private static byte[] bytes(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }

    private static boolean allHave(ClusterHarness cluster, GroupId group,
                                   int count, long lastIndex) {
        return cluster.activeViews(group).size() == count
                && cluster.activeViews(group).stream().allMatch(view ->
                        view.lastLogIndex() == lastIndex
                                && view.commitIndex() == lastIndex);
    }

    private static void assertSameLogs(ClusterHarness cluster, GroupId group,
                                       int count, long lastIndex) {
        int leader = cluster.leaderIndex(group);
        assertTrue(leader >= 0);
        for (long index = 1; index <= lastIndex; index++) {
            LogEntry expected = cluster.server(leader).replica(group).entry(index).orElseThrow();
            for (int node = 0; node < count; node++) {
                assertEquals(expected, cluster.server(node).replica(group)
                        .entry(index).orElseThrow());
            }
        }
    }

    private static int index(ReplicaView view) {
        return Integer.parseInt(view.nodeId().value().substring("node-".length())) - 1;
    }
}

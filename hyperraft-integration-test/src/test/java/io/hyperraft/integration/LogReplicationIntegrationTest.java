package io.hyperraft.integration;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.hyperraft.consensus.leadership.ReplicaRole;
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
            cluster.await(() -> converged(cluster, GROUP, 3), WAIT);
            int leader = cluster.leaderIndex();
            LogEntry entry = append(cluster, leader, GROUP, "one");
            assertEquals(2, entry.index());
            cluster.await(() -> cluster.server(leader).view().commitIndex() == 2
                    && cluster.activeViews().stream().filter(view ->
                            cluster.server(index(view)).replica().entry(2).isPresent())
                            .count() >= 2, WAIT);
            cluster.await(() -> cluster.activeViews().stream()
                    .allMatch(view -> view.commitIndex() == 2), WAIT);
            assertEquals(LogEntryKind.NO_OP,
                    cluster.server(leader).replica().entry(1).orElseThrow().kind());
            assertEquals(entry, cluster.server(leader).replica().entry(2).orElseThrow());
        }
    }

    @Test
    void multipleEntriesConvergeToIdenticalLogs(@TempDir Path temporary) throws Exception {
        try (ClusterHarness cluster = new ClusterHarness(temporary, 3, TIMING)) {
            cluster.startAll();
            cluster.await(() -> converged(cluster, GROUP, 3), WAIT);
            int leader = cluster.leaderIndex();
            for (int index = 1; index <= 12; index++) {
                assertEquals(index + 1, append(cluster, leader, GROUP,
                        "entry-" + index).index());
            }
            cluster.await(() -> allHave(cluster, GROUP, 3, 13), WAIT);
            assertSameLogs(cluster, GROUP, 3, 13);
        }
    }

    @Test
    void loneLeaderAppendsLocallyWithoutCommit(@TempDir Path temporary) throws Exception {
        try (ClusterHarness cluster = new ClusterHarness(temporary, 3, TIMING)) {
            cluster.startAll();
            cluster.await(() -> converged(cluster, GROUP, 3), WAIT);
            int leader = cluster.leaderIndex();
            cluster.await(() -> cluster.server(leader).view().commitIndex() == 1, WAIT);
            for (int index = 0; index < 3; index++) {
                if (index != leader) {
                    cluster.stop(index);
                }
            }
            append(cluster, leader, GROUP, "uncommitted");
            assertEquals(2, cluster.server(leader).view().lastLogIndex());
            long end = System.nanoTime() + Duration.ofMillis(800).toNanos();
            while (System.nanoTime() < end) {
                assertEquals(1, cluster.server(leader).view().commitIndex());
                LockSupport.parkNanos(Duration.ofMillis(20).toNanos());
            }
        }
    }

    @Test
    void disconnectedFollowerCatchesUpFromMissingEntries(@TempDir Path temporary)
            throws Exception {
        try (ClusterHarness cluster = new ClusterHarness(temporary, 3, TIMING)) {
            cluster.startAll();
            cluster.await(() -> converged(cluster, GROUP, 3), WAIT);
            int leader = cluster.leaderIndex();
            int disconnected = (leader + 1) % 3;
            cluster.stop(disconnected);
            for (int index = 1; index <= 8; index++) {
                append(cluster, leader, GROUP, "catchup-" + index);
            }
            cluster.await(() -> cluster.server(leader).view().commitIndex() == 9, WAIT);
            cluster.start(disconnected);
            cluster.await(() -> allHave(cluster, GROUP, 3, 9), WAIT);
            assertSameLogs(cluster, GROUP, 3, 9);
            cluster.await(() -> {
                int currentLeader = cluster.leaderIndex();
                return currentLeader >= 0 && (currentLeader == disconnected
                        || (cluster.server(currentLeader).replica()
                                .progress(cluster.id(disconnected)) != null
                            && cluster.server(currentLeader).replica()
                                .progress(cluster.id(disconnected)).matchIndex() == 9));
            }, WAIT);
            int currentLeader = cluster.leaderIndex();
            if (currentLeader != disconnected) {
                assertEquals(10, cluster.server(currentLeader).replica()
                        .progress(cluster.id(disconnected)).nextIndex());
            }
        }
    }

    @Test
    void conflictingSuffixRejectsBacktracksAndRepairs(@TempDir Path temporary)
            throws Exception {
        try (ClusterHarness cluster = new ClusterHarness(temporary, 5, TIMING)) {
            cluster.startAll();
            cluster.await(() -> converged(cluster, GROUP, 5), WAIT);
            int leader = cluster.leaderIndex();
            append(cluster, leader, GROUP, "committed-prefix");
            cluster.await(() -> cluster.activeViews().stream()
                    .allMatch(view -> view.commitIndex() == 2), WAIT);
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
                    .progress(cluster.id(target)).matchIndex() == 3, WAIT);
            assertEquals(2, cluster.server(leader).view().commitIndex());
            assertEquals(divergent, cluster.server(target).replica().entry(3).orElseThrow());
            cluster.stop(leader);
            cluster.stop(target);
            for (int index : stopped) {
                cluster.start(index);
            }
            cluster.await(() -> cluster.leaderIndex() >= 0, WAIT);
            int newLeader = cluster.leaderIndex();
            LogEntry expected = append(cluster, newLeader, GROUP, "new-suffix");
            assertEquals(4, expected.index());
            assertTrue(expected.term() > divergent.term());
            cluster.await(() -> cluster.server(newLeader).view().commitIndex() == 4, WAIT);
            cluster.stop(newLeader);
            cluster.start(leader);
            cluster.await(() -> cluster.leaderIndex() >= 0
                    && cluster.leaderIndex() != newLeader, WAIT);
            int repairLeader = cluster.leaderIndex();
            long beforeBacktracks = cluster.server(repairLeader).replica()
                    .replicationBacktracks();
            cluster.start(target);
            cluster.await(() -> cluster.server(repairLeader).replica().replicationBacktracks()
                    > beforeBacktracks, WAIT);
            cluster.await(() -> expected.equals(cluster.server(target).replica()
                    .entry(4).orElse(null)), WAIT);
            cluster.start(newLeader);
            cluster.await(() -> allHave(cluster, GROUP, 5, 5), WAIT);
            assertSameLogs(cluster, GROUP, 5, 5);
        }
    }

    @Test
    void failoverRetainsCommittedLogAndContinuesAppending(@TempDir Path temporary)
            throws Exception {
        try (ClusterHarness cluster = new ClusterHarness(temporary, 3, TIMING)) {
            cluster.startAll();
            cluster.await(() -> converged(cluster, GROUP, 3), WAIT);
            int oldLeader = cluster.leaderIndex();
            for (int index = 1; index <= 3; index++) {
                append(cluster, oldLeader, GROUP, "before-" + index);
            }
            cluster.await(() -> allHave(cluster, GROUP, 3, 4), WAIT);
            cluster.stop(oldLeader);
            cluster.await(() -> cluster.leaderIndex() >= 0
                    && cluster.leaderIndex() != oldLeader
                    && cluster.server(cluster.leaderIndex()).view().lastLogIndex() == 5,
                    WAIT);
            int newLeader = cluster.leaderIndex();
            assertEquals(6, append(cluster, newLeader, GROUP, "after-failover").index());
            cluster.await(() -> cluster.server(newLeader).view().commitIndex() == 6, WAIT);
            cluster.start(oldLeader);
            cluster.await(() -> allHave(cluster, GROUP, 3, 6), WAIT);
            assertSameLogs(cluster, GROUP, 3, 6);
        }
    }

    @Test
    void isolatedUncommittedEntryIsOverwrittenAfterFailover(@TempDir Path temporary)
            throws Exception {
        try (ClusterHarness cluster = new ClusterHarness(temporary, 3, TIMING)) {
            cluster.startAll();
            cluster.await(() -> converged(cluster, GROUP, 3), WAIT);
            int oldLeader = cluster.leaderIndex();
            for (int index = 0; index < 3; index++) {
                if (index != oldLeader) {
                    cluster.stop(index);
                }
            }
            LogEntry old = append(cluster, oldLeader, GROUP, "orphan");
            assertEquals(1, cluster.server(oldLeader).view().commitIndex());
            cluster.stop(oldLeader);
            for (int index = 0; index < 3; index++) {
                if (index != oldLeader) {
                    cluster.start(index);
                }
            }
            cluster.await(() -> cluster.leaderIndex() >= 0, WAIT);
            int newLeader = cluster.leaderIndex();
            LogEntry replacement = append(cluster, newLeader, GROUP, "replacement");
            assertEquals(3, replacement.index());
            assertTrue(replacement.term() > old.term());
            cluster.await(() -> cluster.server(newLeader).view().commitIndex() == 3, WAIT);
            cluster.start(oldLeader);
            cluster.await(() -> allHave(cluster, GROUP, 3, 3), WAIT);
            assertSameLogs(cluster, GROUP, 3, 3);
            assertArrayEquals(bytes("replacement"), cluster.server(oldLeader)
                    .replica().entry(3).orElseThrow().payload());
            assertEquals(LogEntryKind.NO_OP,
                    cluster.server(oldLeader).replica().entry(2).orElseThrow().kind());
            assertFalse(old.equals(cluster.server(oldLeader).replica().entry(2).orElseThrow()));
        }
    }

    @Test
    void twoGroupsKeepLogsCommitsAndProgressSeparate(@TempDir Path temporary)
            throws Exception {
        try (ClusterHarness cluster = new ClusterHarness(temporary, 3, TIMING,
                List.of(A, B))) {
            cluster.startAll();
            cluster.await(() -> converged(cluster, A, 3) && converged(cluster, B, 3), WAIT);
            int leaderA = cluster.leaderIndex(A);
            int leaderB = cluster.leaderIndex(B);
            append(cluster, leaderA, A, "account-a");
            cluster.await(() -> allHave(cluster, A, 3, 2), WAIT);
            for (int index = 0; index < 3; index++) {
                assertEquals(1, cluster.server(index).view(B).lastLogIndex());
                assertEquals(1, cluster.server(index).view(B).commitIndex());
            }
            append(cluster, leaderB, B, "account-b");
            cluster.await(() -> allHave(cluster, B, 3, 2), WAIT);
            for (int index = 0; index < 3; index++) {
                assertArrayEquals(bytes("account-a"), cluster.server(index)
                        .replica(A).entry(2).orElseThrow().payload());
                assertArrayEquals(bytes("account-b"), cluster.server(index)
                        .replica(B).entry(2).orElseThrow().payload());
            }
            for (int index = 0; index < 3; index++) {
                if (index != leaderA) {
                    assertEquals(2, cluster.server(leaderA).replica(A)
                            .progress(cluster.id(index)).matchIndex());
                }
                if (index != leaderB) {
                    assertEquals(2, cluster.server(leaderB).replica(B)
                            .progress(cluster.id(index)).matchIndex());
                }
            }
        }
    }

    private static LogEntry append(ClusterHarness cluster, int leader, GroupId group,
                                   String payload) throws Exception {
        return cluster.server(leader).append(group, bytes(payload)).get(5, TimeUnit.SECONDS);
    }

    private static byte[] bytes(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }

    private static boolean converged(ClusterHarness cluster, GroupId group, int count) {
        List<ReplicaView> views = cluster.activeViews(group);
        int leader = cluster.leaderIndex(group);
        if (leader < 0 || views.size() != count) {
            return false;
        }
        ReplicaView leaderView = cluster.server(leader).view(group);
        return views.stream().filter(view -> view.role() == ReplicaRole.LEADER).count() == 1
                && views.stream().allMatch(view -> view.currentTerm() == leaderView.currentTerm()
                        && leaderView.nodeId().equals(view.leaderId())
                        && view.commitIndex() >= 1);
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

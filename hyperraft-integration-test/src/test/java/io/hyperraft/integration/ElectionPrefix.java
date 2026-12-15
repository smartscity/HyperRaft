package io.hyperraft.integration;

import io.hyperraft.consensus.leadership.ReplicaRole;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.log.LogEntryKind;
import io.hyperraft.runtime.replica.ReplicaView;
import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Captures one Group's committed startup history before the first command.
 *
 * <p>Each election may add a no-op. Every replica must have the same prefix
 * with strictly increasing terms. No data or configuration entry can disappear
 * into the starting position used by replication and typed write assertions.
 */
record ElectionPrefix(int leader, long index) {
    static ElectionPrefix await(ClusterHarness cluster, GroupId group, Duration timeout) {
        cluster.await(() -> converged(cluster, group), timeout);
        int leader = cluster.leaderIndex(group);
        assertTrue(leader >= 0);
        var view = cluster.server(leader).view(group);
        long last = view.commitIndex();
        assertTrue(last > 0);
        long term = 0;
        for (long position = 1; position <= last; position++) {
            var entry = cluster.server(leader).replica(group).entry(position).orElseThrow();
            assertEquals(position, entry.index());
            assertEquals(LogEntryKind.NO_OP, entry.kind());
            assertTrue(entry.term() > term);
            for (int node = 0; node < cluster.size(); node++) {
                assertEquals(entry, cluster.server(node).replica(group).entry(position).orElseThrow());
            }
            term = entry.term();
        }
        assertEquals(view.currentTerm(), term);
        return new ElectionPrefix(leader, last);
    }

    static boolean converged(ClusterHarness cluster, GroupId group) {
        return converged(cluster, group, cluster.size());
    }

    /**
     * A deployment can include Nodes that do not host this Group yet.
     */
    static boolean converged(ClusterHarness cluster, GroupId group, int expectedHosts) {
        return converged(cluster.activeViews(group), expectedHosts);
    }

    /**
     * Checks the elected term and committed prefix in the same set of views.
     */
    static boolean converged(List<ReplicaView> views, int expectedHosts) {
        if (views.size() != expectedHosts) {
            return false;
        }
        var leaders = views.stream().filter(view -> view.role() == ReplicaRole.LEADER).toList();
        if (leaders.size() != 1) {
            return false;
        }
        var leaderView = leaders.getFirst();
        return leaderView.commitIndex() > 0
                && leaderView.lastLogTerm() == leaderView.currentTerm()
                && views.stream().allMatch(view -> view.currentTerm() == leaderView.currentTerm()
                        && leaderView.nodeId().equals(view.leaderId())
                        && view.commitIndex() == leaderView.commitIndex()
                        && view.lastLogIndex() == leaderView.commitIndex()
                        && view.lastLogTerm() == leaderView.currentTerm());
    }

    long after(int count) {
        return index + count;
    }
}

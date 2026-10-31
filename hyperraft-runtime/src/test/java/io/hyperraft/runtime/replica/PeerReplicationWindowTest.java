package io.hyperraft.runtime.replica;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.core.membership.model.GroupMembership;
import io.hyperraft.core.membership.model.GroupMembershipConfig;
import io.hyperraft.core.protocol.Replication;
import io.hyperraft.core.protocol.ReplicationResult;
import io.hyperraft.replication.leader.LeaderReplication;
import io.hyperraft.runtime.config.ElectionConfig;
import io.hyperraft.runtime.config.ReplicationWindowSettings;
import io.hyperraft.storage.log.FileLogStorage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import static org.junit.jupiter.api.Assertions.*;

class PeerReplicationWindowTest {
    private static final NodeId LOCAL = new NodeId("local");
    private static final NodeId PEER = new NodeId("peer");

    @ParameterizedTest
    @ValueSource(ints = {1, 2, 4, 8})
    void boundedWindowsRetireOutOfOrderAckAndIgnoreStaleConflict(int limit, @TempDir Path root) {
        var log = new FileLogStorage(root, LOCAL, new GroupId("windows"));
        var session = session(log, limit);
        for (int index = 1; index <= limit; index++) {
            var entry = new LogEntry(index, 1, new byte[] {(byte) index});
            log.append(entry);
            assertEquals(index, session.nextIndex(PEER));
            session.track(PEER, index, session.next(PEER, 1, 0, List.of(entry)), 0);
            assertEquals(0, session.progress(PEER).matchIndex());
        }
        assertFalse(session.readyForAppend(PEER, 0));
        assertThrows(IllegalStateException.class, () -> session.track(PEER, 99,
                new Replication(1, LOCAL, limit, 1, 0,
                        List.of(new LogEntry(limit + 1, 1, new byte[] {1}))), 0));
        var retry = session.retry(PEER, 300_000_000L);
        assertEquals(1, retry.id());
        assertEquals(LeaderReplicationSession.Acknowledgement.ADVANCED,
                session.acknowledge(reply(limit, true, limit, 0), 1));
        assertEquals(limit, session.progress(PEER).matchIndex());
        assertEquals(limit, session.committableIndex(1, 0));
        assertFalse(session.hasInflight(PEER));
        assertEquals(LeaderReplicationSession.Acknowledgement.IGNORED,
                session.acknowledge(reply(1, false, 0, 1), 1));
        assertEquals(limit + 1, session.nextIndex(PEER));
    }

    @Test
    void byteBudgetIsIndependentAndRetriesDoNotReserveAgain() {
        var window = new PeerReplicationWindow(new ReplicationWindowSettings(8, 48 * 1024));
        var request = new Replication(1, LOCAL, 0, 0, 0,
                List.of(new LogEntry(1, 1, new byte[32768])));
        window.track(new LeaderReplicationSession.Request(1, request, 10));
        assertFalse(window.canSend());
        assertSame(request, window.retry(11, 100).replication());
        assertThrows(IllegalStateException.class, () -> window.track(new LeaderReplicationSession.Request(
                2, new Replication(1, LOCAL, 1, 1, 0,
                        List.of(new LogEntry(2, 1, new byte[32768]))), 10)));
        window.clear();
        assertTrue(window.canSend());
    }

    @Test
    void conflictClearsSpeculationAndSnapshotOrTermLossRetiresIds(@TempDir Path root) {
        var log = new FileLogStorage(root, LOCAL, new GroupId("conflicts"));
        var session = session(log, 4);
        for (int index = 1; index <= 4; index++) {
            var entry = new LogEntry(index, 1, new byte[] {1});
            log.append(entry);
            session.track(PEER, index, session.next(PEER, 1, 0, List.of(entry)), 0);
        }
        assertEquals(LeaderReplicationSession.Acknowledgement.REWOUND,
                session.acknowledge(reply(2, false, 0, 1), 1));
        assertFalse(session.hasInflight(PEER));
        assertEquals(1, session.nextIndex(PEER));
        assertEquals(LeaderReplicationSession.Acknowledgement.IGNORED,
                session.acknowledge(reply(4, true, 4, 0), 1));
        session.track(PEER, 10, session.tryNextInMemory(PEER, 1, 0), 0);
        session.snapshotInstalled(PEER, 4);
        assertFalse(session.hasInflight(PEER));
        session.stop();
        session.start();
        assertEquals(LeaderReplicationSession.Acknowledgement.IGNORED,
                session.acknowledge(reply(10, true, 4, 0), 2));
    }

    private LeaderReplicationSession session(FileLogStorage log, int requests) {
        var membership = GroupMembership.bootstrap(GroupMembershipConfig.voters(Set.of(LOCAL, PEER)));
        var session = new LeaderReplicationSession(new LeaderReplication(LOCAL, membership, log),
                new ElectionConfig(Duration.ofSeconds(1), Duration.ofSeconds(2), Duration.ofMillis(100)));
        session.configure(new ReplicationWindowSettings(requests, requests * 48 * 1024));
        session.start();
        return session;
    }

    private PeerRequest<ReplicationResult> reply(long id, boolean success, long match, long conflict) {
        return new PeerRequest<>(PEER, id, new ReplicationResult(1, success, match, conflict));
    }
}

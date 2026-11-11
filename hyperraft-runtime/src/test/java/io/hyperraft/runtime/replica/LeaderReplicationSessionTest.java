package io.hyperraft.runtime.replica;

import static org.junit.jupiter.api.Assertions.*;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.core.membership.model.GroupMembership;
import io.hyperraft.core.membership.model.GroupMembershipConfig;
import io.hyperraft.core.protocol.Replication;
import io.hyperraft.core.protocol.ReplicationResult;
import io.hyperraft.replication.leader.LeaderReplication;
import io.hyperraft.runtime.config.ElectionConfig;
import io.hyperraft.storage.log.FileLogStorage;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Exercises delayed durable acknowledgements across repeated retry deadlines.
 */
class LeaderReplicationSessionTest {
    private static final NodeId LOCAL = new NodeId("local");
    private static final NodeId PEER = new NodeId("peer");
    private static final GroupId GROUP = new GroupId("retry");
    private static final long TIMEOUT = 300_000_000L;

    @Test
    void repeatedTimeoutsPreserveOriginalDurableAckAndPayload(@TempDir Path root) {
        var log = new FileLogStorage(root, LOCAL, GROUP);
        var session = session(log);
        var entry = new LogEntry(1, 1, new byte[] {42});
        var request = session.next(PEER, 1, 0, List.of(entry));
        session.track(PEER, 17, request, 0);
        assertNull(session.retry(PEER, TIMEOUT - 1));
        for (int retry = 1; retry <= 100; retry++) {
            var attempt = session.retry(PEER, retry * TIMEOUT);
            assertEquals(17, attempt.id());
            assertSame(request, attempt.replication());
            assertFalse(session.readyForAppend(PEER, retry * TIMEOUT));
        }
        log.append(entry);
        assertEquals(LeaderReplicationSession.Acknowledgement.ADVANCED,
                session.acknowledge(reply(17, true, 1, 0), 1));
        assertEquals(1, session.committableIndex(1, 0));
        assertTrue(session.ready(PEER, 100 * TIMEOUT));
        assertNull(session.retry(PEER, 101 * TIMEOUT));
        assertEquals(LeaderReplicationSession.Acknowledgement.IGNORED,
                session.acknowledge(reply(17, false, 0, 1), 1));
        assertEquals(1, session.progress(PEER).matchIndex());
    }

    @Test
    void acknowledgementCannotClaimUnsentOrUndurableEntries(@TempDir Path root) {
        var log = new FileLogStorage(root, LOCAL, GROUP);
        var session = session(log);
        var entry = new LogEntry(1, 1, new byte[] {42});
        var request = session.next(PEER, 1, 0, List.of(entry));
        session.track(PEER, 17, request, 0);
        assertEquals(LeaderReplicationSession.Acknowledgement.DEFERRED,
                session.acknowledge(reply(17, true, 100, 0), 1));
        assertTrue(session.readyForAppend(PEER, TIMEOUT), "remote durability frees the send window");
        assertEquals(2, session.nextIndex(PEER));
        assertNull(session.retry(PEER, TIMEOUT));
        assertEquals(0, session.committableIndex(1, 0));
        assertEquals(0, session.progress(PEER).matchIndex());
        log.append(List.of(entry, new LogEntry(2, 1, new byte[] {43})));
        assertTrue(session.promoteDurable(1));
        assertFalse(session.promoteDurable(1));
        assertEquals(1, session.committableIndex(1, 0));
        assertEquals(1, session.progress(PEER).matchIndex());
    }

    @Test
    void emptyProbeCanBeSupersededButDataAndOldEpochCannot(@TempDir Path root) {
        var log = new FileLogStorage(root, LOCAL, GROUP);
        var session = session(log);
        session.track(PEER, 10, session.next(PEER, 1, 0, List.of()), 0);
        assertTrue(session.readyForAppend(PEER, 1));
        var entry = new LogEntry(1, 1, new byte[] {1});
        var request = session.next(PEER, 1, 0, List.of(entry));
        session.track(PEER, 11, request, 1);
        assertThrows(IllegalStateException.class, () -> session.track(PEER, 12, request, TIMEOUT));
        assertEquals(LeaderReplicationSession.Acknowledgement.IGNORED,
                session.acknowledge(reply(10, false, 0, 1), 1));
        assertEquals(LeaderReplicationSession.Acknowledgement.IGNORED,
                session.acknowledge(reply(11, true, 1, 0), 2));
        session.stop();
        session.start();
        assertNull(session.retry(PEER, TIMEOUT));
        assertEquals(LeaderReplicationSession.Acknowledgement.IGNORED,
                session.acknowledge(reply(11, true, 1, 0), 1));
    }

    @Test
    void conflictAndSnapshotReleaseRetainedAttempt(@TempDir Path root) {
        var log = new FileLogStorage(root, LOCAL, GROUP);
        log.append(new LogEntry(1, 1, new byte[] {1}));
        var session = session(log);
        session.track(PEER, 10, session.next(PEER, 1, 0, List.of()), 0);
        assertEquals(LeaderReplicationSession.Acknowledgement.REWOUND,
                session.acknowledge(reply(10, false, 0, 1), 1));
        assertEquals(1, session.progress(PEER).nextIndex());
        session.track(PEER, 11, session.next(PEER, 1, 0, List.of(log.entry(1).orElseThrow())), 1);
        session.snapshotInstalled(PEER, 1);
        assertNull(session.retry(PEER, TIMEOUT + 1));
        assertEquals(LeaderReplicationSession.Acknowledgement.IGNORED,
                session.acknowledge(reply(11, false, 0, 1), 1));
        assertEquals(2, session.progress(PEER).nextIndex());
    }

    @Test
    void earlyClaimIsRetiredOnEpochLossAndInvalidAckKeepsRetry(@TempDir Path root) {
        var log = new FileLogStorage(root, LOCAL, GROUP);
        var session = session(log);
        var entry = new LogEntry(1, 1, new byte[] {42});
        var request = session.next(PEER, 1, 0, List.of(entry));
        session.track(PEER, 20, request, 0);
        assertEquals(LeaderReplicationSession.Acknowledgement.DEFERRED,
                session.acknowledge(reply(20, true, 1, 0), 1));
        session.stop();
        session.start();
        log.append(entry);
        assertFalse(session.promoteDurable(1));
        assertEquals(0, session.committableIndex(1, 0));
        assertEquals(LeaderReplicationSession.Acknowledgement.IGNORED,
                session.acknowledge(reply(20, true, 1, 0), 1));
        session.track(PEER, 21, new Replication(1, LOCAL, 1, 1, 0, List.of()), 0);
        assertEquals(LeaderReplicationSession.Acknowledgement.IGNORED,
                session.acknowledge(reply(21, true, 0, 0), 1));
        assertEquals(21, session.retry(PEER, TIMEOUT).id());
    }

    @Test
    void remotePrefixContinuesAcrossSeveralUndurableBatches(@TempDir Path root) {
        var log = new FileLogStorage(root, LOCAL, GROUP);
        var session = session(log);
        var first = new LogEntry(1, 1, new byte[] {1});
        var second = new LogEntry(2, 1, new byte[] {2});
        session.track(PEER, 30, new Replication(1, LOCAL, 0, 0, 0, List.of(first)), 0);
        assertEquals(LeaderReplicationSession.Acknowledgement.DEFERRED,
                session.acknowledge(reply(30, true, 1, 0), 1));
        assertEquals(2, session.nextIndex(PEER));
        session.track(PEER, 31, new Replication(1, LOCAL, 1, 1, 0, List.of(second)), 1);
        assertEquals(LeaderReplicationSession.Acknowledgement.DEFERRED,
                session.acknowledge(reply(31, true, 2, 0), 1));
        assertEquals(3, session.nextIndex(PEER));
        assertEquals(0, session.committableIndex(1, 0));
        assertEquals(0, session.progress(PEER).matchIndex());
        log.append(first);
        assertTrue(session.promoteDurable(1));
        assertEquals(1, session.progress(PEER).matchIndex());
        assertEquals(1, session.committableIndex(1, 0));
        assertEquals(3, session.nextIndex(PEER), "partial promotion retains the remote send cursor");
        log.append(second);
        assertTrue(session.promoteDurable(1));
        assertEquals(2, session.committableIndex(1, 0));
        assertFalse(session.promoteDurable(1));
        assertEquals(LeaderReplicationSession.Acknowledgement.IGNORED,
                session.acknowledge(reply(30, false, 0, 1), 1));
    }

    @Test
    void conflictInvalidatesRemotePrefixBeforeLocalDurability(@TempDir Path root) {
        var log = new FileLogStorage(root, LOCAL, GROUP);
        var session = session(log);
        var first = new LogEntry(1, 1, new byte[] {1});
        var second = new LogEntry(2, 1, new byte[] {2});
        session.track(PEER, 40, new Replication(1, LOCAL, 0, 0, 0, List.of(first)), 0);
        session.acknowledge(reply(40, true, 1, 0), 1);
        session.track(PEER, 41, new Replication(1, LOCAL, 1, 1, 0, List.of(second)), 1);
        assertEquals(LeaderReplicationSession.Acknowledgement.REWOUND,
                session.acknowledge(reply(41, false, 0, 1), 1));
        log.append(List.of(first, second));
        assertFalse(session.promoteDurable(1));
        assertEquals(0, session.committableIndex(1, 0));
        assertEquals(1, session.nextIndex(PEER));
    }

    private LeaderReplicationSession session(FileLogStorage log) {
        var membership = GroupMembership.bootstrap(GroupMembershipConfig.voters(Set.of(LOCAL, PEER)));
        var session = new LeaderReplicationSession(new LeaderReplication(LOCAL, membership, log),
                new ElectionConfig(Duration.ofSeconds(1), Duration.ofSeconds(2), Duration.ofMillis(100)));
        session.start();
        return session;
    }

    private PeerRequest<ReplicationResult> reply(long id, boolean success, long match, long conflict) {
        return new PeerRequest<>(PEER, id, new ReplicationResult(1, success, match, conflict));
    }
}

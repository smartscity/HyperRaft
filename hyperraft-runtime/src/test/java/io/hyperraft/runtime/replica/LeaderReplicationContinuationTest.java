package io.hyperraft.runtime.replica;

import static io.hyperraft.runtime.replica.LeaderReplicationSession.Acknowledgement.ADVANCED;
import static io.hyperraft.runtime.replica.LeaderReplicationSession.Acknowledgement.DEFERRED;
import static io.hyperraft.runtime.replica.LeaderReplicationSession.Acknowledgement.IGNORED;
import static org.junit.jupiter.api.Assertions.*;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.core.log.LogEntryKind;
import io.hyperraft.core.membership.model.GroupMembership;
import io.hyperraft.core.membership.model.GroupMembershipConfig;
import io.hyperraft.core.protocol.Replication;
import io.hyperraft.core.protocol.ReplicationResult;
import io.hyperraft.replication.leader.LeaderReplication;
import io.hyperraft.runtime.config.ElectionConfig;
import io.hyperraft.runtime.config.ReplicationWindowSettings;
import io.hyperraft.storage.log.FileLogStorage;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Two independently correlated RPCs share one local durability boundary.
 * A real log exposes only the prior term until the single append succeeds.
 */
class LeaderReplicationContinuationTest {
    private static final NodeId LOCAL = new NodeId("local");
    private static final NodeId PEER = new NodeId("peer");
    private static final NodeId OTHER = new NodeId("other");
    private static final GroupId GROUP = new GroupId("continuation");
    private static final List<LogEntry> BATCH = IntStream.rangeClosed(2, 65)
            .mapToObj(index -> new LogEntry(index, 2, new byte[] {(byte) index})).toList();
    private static final List<LogEntry> FIRST = BATCH.subList(0, 32);
    private static final List<LogEntry> SECOND = BATCH.subList(32, 64);

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void eitherAckOrderPromotesOnlyTheHighestCorrelatedClaimOnce(boolean laterFirst, @TempDir Path root) {
        var log = seeded(root);
        var session = trackedPair(log);
        if (laterFirst) {
            assertEquals(DEFERRED, session.acknowledge(success(102, 65), 2));
            assertEquals(IGNORED, session.acknowledge(success(101, 33), 2));
        } else {
            assertEquals(DEFERRED, session.acknowledge(success(101, 33), 2));
            assertEquals(IGNORED, session.acknowledge(success(101, 65), 2));
            assertEquals(DEFERRED, session.acknowledge(success(102, 65), 2));
        }
        assertEquals(IGNORED, session.acknowledge(success(102, 65), 2));
        assertFalse(session.hasInflight(PEER));
        assertFalse(session.readyForAppend(PEER, 1));
        assertFalse(session.promoteDurable(2));
        assertEquals(0, session.progress(PEER).matchIndex());
        assertEquals(1, session.committableIndex(2, 1));

        log.append(BATCH);
        assertEquals(0, session.progress(PEER).matchIndex());
        assertTrue(session.promoteDurable(2));
        assertFalse(session.promoteDurable(2));
        assertEquals(65, session.progress(PEER).matchIndex());
        assertEquals(66, session.nextIndex(PEER));
        assertEquals(65, session.committableIndex(2, 1));
        assertEquals(1, log.commitIndex(), "a quorum decision alone cannot publish a commit");
        assertTrue(session.readyForAppend(PEER, 2));
    }

    @Test
    void secondAckAfterPublicationRetiresTheEarlierClaimImmediately(@TempDir Path root) {
        var log = seeded(root);
        var session = trackedPair(log);
        assertEquals(DEFERRED, session.acknowledge(success(101, 33), 2));
        log.append(BATCH);
        assertEquals(ADVANCED, session.acknowledge(success(102, 65), 2));
        assertTrue(session.readyForAppend(PEER, 1));
        assertFalse(session.promoteDurable(2));
        assertEquals(IGNORED, session.acknowledge(success(101, 33), 2));
        assertEquals(65, session.progress(PEER).matchIndex());
        assertEquals(66, session.nextIndex(PEER));
    }

    @Test
    void overclaimOnFirstCannotProveSecondOrRetireItsRetry(@TempDir Path root) {
        var log = seeded(root);
        var session = trackedPair(log);
        assertEquals(DEFERRED, session.acknowledge(success(101, 999), 2));
        assertEquals(IGNORED, session.acknowledge(success(102, 32), 2));
        assertEquals(IGNORED, session.acknowledge(success(102, 65), 3));
        assertEquals(IGNORED, session.acknowledge(new PeerRequest<>(OTHER, 102,
                new ReplicationResult(2, true, 65, 0)), 2));
        log.append(BATCH);
        assertTrue(session.promoteDurable(2));
        assertEquals(33, session.committableIndex(2, 1));
        assertEquals(33, session.progress(PEER).matchIndex());
        assertEquals(102, session.retry(PEER, 400_000_000L).id());
        assertEquals(ADVANCED, session.acknowledge(success(102, 999), 2));
        assertEquals(65, session.progress(PEER).matchIndex());
    }

    @Test
    void epochLossAndSnapshotDiscardThePair(@TempDir Path root) {
        var log = seeded(root);
        var former = trackedPair(log);
        var snapshot = trackedPair(log);
        for (var session : List.of(former, snapshot)) {
            assertEquals(DEFERRED, session.acknowledge(success(101, 33), 2));
            assertEquals(DEFERRED, session.acknowledge(success(102, 65), 2));
        }
        former.stop();
        former.start();
        snapshot.snapshotInstalled(PEER, 1);
        log.append(BATCH);
        assertFalse(former.promoteDurable(2));
        assertFalse(snapshot.promoteDurable(2));
        assertEquals(0, former.progress(PEER).matchIndex());
        assertEquals(1, snapshot.progress(PEER).matchIndex());
        assertEquals(IGNORED, former.acknowledge(success(102, 65), 2));
    }

    @Test
    void continuationRequiresTheTrackedTailAndOneMoreFullCredit(@TempDir Path root) {
        var log = seeded(root);
        for (var limits : List.of(new ReplicationWindowSettings(1, 96 * 1024),
                new ReplicationWindowSettings(2, 48 * 1024))) {
            var session = session(log, limits);
            var first = session.next(PEER, 2, 1, FIRST);
            session.track(PEER, 101, first, 0);
            assertNull(session.continuation(PEER, first, SECOND));
        }
        var session = session(log, new ReplicationWindowSettings(4, 192 * 1024));
        var first = session.next(PEER, 2, 1, FIRST);
        assertNull(session.continuation(PEER, first, SECOND));
        session.track(PEER, 101, first, 0);
        assertNull(session.continuation(OTHER, first, SECOND));
        assertNull(session.continuation(PEER, new Replication(2, LOCAL, 1, 1, 1, FIRST), SECOND));
        assertNull(session.continuation(PEER, first, List.of()));
        assertNull(session.continuation(PEER, first, SECOND.subList(1, 32)));
        assertNull(session.continuation(PEER, first, List.of(new LogEntry(34, 3, new byte[] {1}))));
        assertNull(session.continuation(PEER, first,
                List.of(new LogEntry(34, 2, LogEntryKind.CONFIGURATION, new byte[] {1}))));
        assertNull(session.continuation(PEER, first,
                List.of(new LogEntry(34, 2, new byte[32768]), new LogEntry(35, 2, new byte[32768]))));
        assertNull(session.continuation(PEER, first, IntStream.rangeClosed(34, 66)
                .mapToObj(index -> new LogEntry(index, 2, new byte[] {1})).toList()));
        var second = session.continuation(PEER, first, SECOND);
        assertNotNull(second);
        assertThrows(IllegalStateException.class, () -> session.track(PEER, 101, second, 0));
        session.track(PEER, 102, second, 0);
        assertNull(session.continuation(PEER, first, SECOND));
    }

    private static FileLogStorage seeded(Path root) {
        var log = new FileLogStorage(root, LOCAL, GROUP);
        log.append(new LogEntry(1, 1, new byte[] {1}));
        log.commit(1);
        return log;
    }

    private static LeaderReplicationSession trackedPair(FileLogStorage log) {
        var session = session(log, new ReplicationWindowSettings(2, 96 * 1024));
        var first = session.next(PEER, 2, 1, FIRST);
        session.track(PEER, 101, first, 0);
        assertEquals(0, log.term(33));
        var second = session.continuation(PEER, first, SECOND);
        assertEquals(new Replication(2, LOCAL, 33, 2, 1, SECOND), second);
        session.track(PEER, 102, second, 1);
        assertFalse(session.readyForAppend(PEER, 2));
        return session;
    }

    private static LeaderReplicationSession session(FileLogStorage log, ReplicationWindowSettings limits) {
        var membership = GroupMembership.bootstrap(GroupMembershipConfig.voters(Set.of(LOCAL, PEER)));
        var session = new LeaderReplicationSession(new LeaderReplication(LOCAL, membership, log),
                new ElectionConfig(Duration.ofSeconds(1), Duration.ofSeconds(2), Duration.ofMillis(100)));
        session.configure(limits);
        session.start();
        return session;
    }

    private static PeerRequest<ReplicationResult> success(long id, long match) {
        return new PeerRequest<>(PEER, id, new ReplicationResult(2, true, match, 0));
    }
}

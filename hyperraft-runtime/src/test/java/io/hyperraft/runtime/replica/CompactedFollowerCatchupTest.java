package io.hyperraft.runtime.replica;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.core.log.LogEntryKind;
import io.hyperraft.core.membership.model.GroupMembership;
import io.hyperraft.core.membership.model.GroupMembershipConfig;
import io.hyperraft.core.protocol.Replication;
import io.hyperraft.core.protocol.ReplicationResult;
import io.hyperraft.replication.follower.FollowerReplication;
import io.hyperraft.replication.leader.LeaderReplication;
import io.hyperraft.runtime.config.ElectionConfig;
import io.hyperraft.runtime.config.ReplicationWindowSettings;
import io.hyperraft.storage.log.FileLogStorage;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.stream.LongStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Drives the real replication session and durable follower decisions across lost responses.
 */
class CompactedFollowerCatchupTest {
    private static final NodeId A = new NodeId("a");
    private static final NodeId B = new NodeId("b");
    private static final NodeId C = new NodeId("c");
    private static final GroupId GROUP = new GroupId("catchup");
    private static final long TERM = 2;

    @Test
    void lostAckThenRemoteCompactionRequiresFreshPrefixProof(@TempDir Path directory) {
        var leader = log(directory, A, 11);
        var follower = log(directory, B, 10);
        var other = log(directory, C, 11);
        var session = session(leader, 1);
        leader.append(new LogEntry(12, TERM, LogEntryKind.NO_OP, new byte[0]));
        replicate(session, leader, other, C, 1);
        leader.commit(session.committableIndex(TERM, 11));
        assertEquals(12, leader.commitIndex());
        replicate(session, leader, follower, B, 2);
        assertEquals(11, session.nextIndex(B));

        var catchup = session.next(B, TERM, leader.commitIndex());
        session.track(B, 3, catchup, 0);
        assertTrue(persist(follower, catchup).success());
        follower.compactPrefix(12, TERM);
        leader.append(new LogEntry(13, TERM, new byte[] {13}));
        var retry = session.retry(B, 500_000_000L);
        var rejection = persist(follower, retry.replication());
        assertFalse(rejection.success());
        assertEquals(13, rejection.conflictIndex());
        session.acknowledge(new PeerRequest<>(B, retry.id(), rejection), TERM);

        assertEquals(13, session.nextIndex(B));
        assertEquals(0, session.progress(B).matchIndex());
        assertEquals(12, session.committableIndex(TERM, 12));
        assertFalse(session.needsSnapshot(B));
        var probe = replicate(session, leader, follower, B, 4);
        assertEquals(12, probe.prevLogIndex());
        assertEquals(TERM, probe.prevLogTerm());
        assertEquals(13, session.progress(B).matchIndex());
        assertEquals(13, session.committableIndex(TERM, 12));
    }

    @Test
    void rejectionFromLaterFlightCannotTurnShortLogIntoCompactionHint(@TempDir Path directory) {
        var leader = log(directory, A, 0);
        var session = session(leader, 2);
        leader.append(entries(40));
        session.track(B, 1, session.next(B, TERM, 0), 0);
        var second = session.next(B, TERM, 0);
        assertEquals(32, second.prevLogIndex());
        session.track(B, 2, second, 0);
        reject(session, 2, TERM, 11);
        assertEquals(1, session.nextIndex(B));
        assertFalse(session.hasInflight(B));
        assertEquals(LeaderReplicationSession.Acknowledgement.IGNORED,
                session.acknowledge(new PeerRequest<>(B, 1, new ReplicationResult(TERM, true, 32, 0)), TERM));
        assertEquals(0, session.progress(B).matchIndex());
    }

    @Test
    void onlyLiveBoundedHintCanMoveCursorAndEmptyProbeStillRequiresSuccess(@TempDir Path directory) {
        var leader = log(directory, A, 0);
        var session = session(leader, 2);
        leader.append(entries(40));
        session.track(B, 1, session.next(B, TERM, 0), 0);
        session.track(B, 2, session.next(B, TERM, 0), 0);
        reject(session, 1, TERM - 1, 41);
        reject(session, 3, TERM, 41);
        assertEquals(1, session.progress(B).nextIndex());
        assertTrue(session.hasInflight(B));
        reject(session, 1, TERM, 41);
        assertFalse(session.hasInflight(B));
        assertEquals(41, session.nextIndex(B));
        assertEquals(0, session.progress(B).matchIndex());
        reject(session, 2, TERM, 1);
        var probe = session.next(B, TERM, 0);
        assertEquals(40, probe.prevLogIndex());
        assertTrue(probe.entries().isEmpty());
        session.track(B, 4, probe, 0);
        session.acknowledge(new PeerRequest<>(B, 4, new ReplicationResult(TERM, true, 40, 0)), TERM);
        assertEquals(40, session.progress(B).matchIndex());
    }

    @Test
    void impossibleHintCannotSkipLeaderSnapshotOrInventProgress(@TempDir Path directory) {
        var leader = log(directory, A, 0);
        var session = session(leader, 1);
        leader.append(entries(12));
        leader.commit(12);
        session.track(B, 1, session.next(B, TERM, 12), 0);
        leader.compactPrefix(12, 1);
        reject(session, 1, TERM, Long.MAX_VALUE);
        assertTrue(session.needsSnapshot(B));
        assertEquals(0, session.progress(B).matchIndex());
        session.snapshotInstalled(B, 12);
        assertFalse(session.needsSnapshot(B));
        assertEquals(13, session.nextIndex(B));
    }

    private static void reject(LeaderReplicationSession session, long id, long term, long hint) {
        session.acknowledge(new PeerRequest<>(B, id, new ReplicationResult(term, false, 0, hint)), TERM);
    }

    private static Replication replicate(LeaderReplicationSession session, FileLogStorage leader,
                                         FileLogStorage target, NodeId peer, long id) {
        var request = session.next(peer, TERM, leader.commitIndex());
        session.track(peer, id, request, 0);
        session.acknowledge(new PeerRequest<>(peer, id, persist(target, request)), TERM);
        return request;
    }

    private static ReplicationResult persist(FileLogStorage log, Replication request) {
        var decision = new FollowerReplication().inspect(log, request);
        if (decision.accepted()) {
            log.replaceSuffix(decision.keepIndex(), decision.replacement(), decision.commitIndex());
        }
        return new ReplicationResult(TERM, decision.accepted(), decision.matchIndex(), decision.conflictIndex());
    }

    private static FileLogStorage log(Path directory, NodeId node, int count) {
        var log = new FileLogStorage(directory, node, GROUP);
        if (count > 0) {
            log.append(entries(count));
            log.commit(count);
        }
        return log;
    }

    private static List<LogEntry> entries(int count) {
        return LongStream.rangeClosed(1, count)
                .mapToObj(index -> new LogEntry(index, 1, new byte[] {(byte) index}))
                .toList();
    }

    private static LeaderReplicationSession session(FileLogStorage log, int window) {
        var membership = GroupMembership.bootstrap(GroupMembershipConfig.voters(Set.of(A, B, C)));
        var timing = new ElectionConfig(Duration.ofMillis(300), Duration.ofMillis(600), Duration.ofMillis(50));
        var session = new LeaderReplicationSession(new LeaderReplication(A, membership, log), timing);
        session.configure(new ReplicationWindowSettings(window, window * 48 * 1024));
        session.start();
        return session;
    }
}

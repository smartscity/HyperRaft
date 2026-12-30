package io.hyperraft.replication;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.core.membership.model.GroupMembership;
import io.hyperraft.core.membership.model.GroupMembershipConfig;
import io.hyperraft.core.protocol.Replication;
import io.hyperraft.replication.follower.FollowerReplication;
import io.hyperraft.replication.leader.LeaderReplication;
import io.hyperraft.storage.log.FileLogStorage;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Set;

class ReplicationSafetyTest {
    private static final NodeId LOCAL = new NodeId("node-1");
    private static final NodeId PEER = new NodeId("node-2");
    private static final NodeId THIRD = new NodeId("node-3");

    @Test
    void exactTailStillRequiresPrefixTermAndCapsAdvertisedCommit(@TempDir Path root) {
        var log = new FileLogStorage(root, LOCAL, new GroupId("tail"));
        log.append(new LogEntry(1, 1, new byte[] {1}));
        log.commit(1);
        var replication = new FollowerReplication();
        var entries = List.of(new LogEntry(2, 2, new byte[] {2}));
        var conflict = new Replication(2, PEER, 1, 2, 99, entries);
        assertFalse(replication.inspect(log, conflict).accepted());
        var accepted = replication.inspect(log, new Replication(2, PEER, 1, 1, 99, entries));
        assertTrue(accepted.accepted());
        assertEquals(1, accepted.keepIndex());
        assertEquals(2, accepted.matchIndex());
        assertEquals(2, accepted.commitIndex());
        assertEquals(entries, accepted.replacement());
        var empty = replication.inspect(log, new Replication(2, PEER, 1, 1, 0, List.of()));
        assertEquals(1, empty.commitIndex());
        assertTrue(empty.replacement().isEmpty());
        assertEquals(1, log.lastIndex());
    }

    @Test
    void followerWithShortLog_capsLeaderCommitAtLocalEndWithoutRegression(@TempDir Path root) {
        FileLogStorage log = new FileLogStorage(root, LOCAL, new GroupId("group"));
        log.append(new LogEntry(1, 1, new byte[] {1}));
        log.append(new LogEntry(2, 1, new byte[] {2}));
        FollowerReplication follower = new FollowerReplication();

        Replication ahead = new Replication(2, PEER, 2, 1, 10, List.of());
        FollowerReplication.Decision capped = follower.inspect(log, ahead);
        assertEquals(2, capped.commitIndex());
        assertEquals(2, capped.matchIndex());

        log.commit(1);
        Replication staleCommit = new Replication(2, PEER, 2, 1, 0, List.of());
        assertEquals(1, follower.inspect(log, staleCommit).commitIndex());
    }

    @Test
    void majorityOfOldTermEntryCannotCommitUntilCurrentTermEntryDoes(@TempDir Path root) {
        FileLogStorage log = new FileLogStorage(root, LOCAL, new GroupId("group"));
        log.append(new LogEntry(1, 1, new byte[] {1}));
        GroupMembership membership =
                GroupMembership.bootstrap(GroupMembershipConfig.voters(Set.of(
                                LOCAL,
                                PEER,
                                THIRD)));
        LeaderReplication leader = new LeaderReplication(LOCAL, membership, log);
        leader.start();
        leader.advance(PEER, 1);
        assertEquals(0, leader.committableIndex(2, 0));
        log.append(new LogEntry(2, 2, new byte[] {2}));
        leader.advance(PEER, 2);
        assertEquals(2, leader.committableIndex(2, 0));
    }

    @Test
    void followerRejectsConflictAtCommittedIndex(@TempDir Path root) {
        FileLogStorage log = new FileLogStorage(root, LOCAL, new GroupId("group"));
        log.append(new LogEntry(1, 1, new byte[] {1}));
        log.commit(1);
        Replication conflicting =
                new Replication(2, PEER, 0, 0, 0, List.of(new LogEntry(1, 2, new byte[] {2})));
        FollowerReplication.Decision decision = new FollowerReplication().inspect(log, conflicting);
        assertFalse(decision.accepted());
        assertEquals(1, log.commitIndex());
        assertEquals(1, log.entry(1).orElseThrow().term());
    }

    @Test
    void duplicateReplicationProducesNoSecondAppend(@TempDir Path root) {
        FileLogStorage log = new FileLogStorage(root, LOCAL, new GroupId("group"));
        LogEntry entry = new LogEntry(1, 2, new byte[] {7});
        log.append(entry);
        Replication duplicate = new Replication(2, PEER, 0, 0, 0, List.of(entry));

        FollowerReplication.Decision first = new FollowerReplication().inspect(log, duplicate);
        FollowerReplication.Decision second = new FollowerReplication().inspect(log, duplicate);
        assertEquals(List.of(), first.replacement());
        assertEquals(List.of(), second.replacement());
        assertEquals(1, second.matchIndex());
        assertEquals(1, log.lastIndex());
        assertEquals(entry, log.entry(1).orElseThrow());
    }

    @Test
    void staleReplicationPrefixCannotReplaceNewerLog(@TempDir Path root) {
        FileLogStorage log = new FileLogStorage(root, LOCAL, new GroupId("group"));
        LogEntry newer = new LogEntry(1, 2, new byte[] {9});
        log.append(newer);
        Replication stale =
                new Replication(1, PEER, 1, 1, 0, List.of(new LogEntry(2, 1, new byte[] {3})));

        FollowerReplication.Decision decision = new FollowerReplication().inspect(log, stale);
        assertFalse(decision.accepted());
        assertEquals(1, decision.conflictIndex());
        assertEquals(1, log.lastIndex());
        assertEquals(newer, log.entry(1).orElseThrow());
    }
}

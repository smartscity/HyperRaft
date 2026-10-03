package io.hyperraft.replication;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.core.membership.model.GroupMembership;
import io.hyperraft.core.membership.model.GroupMembershipConfig;
import io.hyperraft.core.membership.model.JointMembership;
import io.hyperraft.replication.leader.LeaderReplication;
import io.hyperraft.storage.log.FileLogStorage;
import java.nio.file.Path;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Checks commit decisions with learner and overlapping Joint voter sets.
 */
final class MembershipCommitTest {
    private static final NodeId A = new NodeId("A");
    private static final NodeId B = new NodeId("B");
    private static final NodeId C = new NodeId("C");
    private static final NodeId D = new NodeId("D");
    private static final NodeId E = new NodeId("E");

    @Test
    void learnerAcknowledgementCannotCommit(@TempDir Path root) {
        FileLogStorage log = entry(root);
        GroupMembership membership = GroupMembership.bootstrap(
                new GroupMembershipConfig(Set.of(A, B, C), Set.of(D)));
        LeaderReplication leader = new LeaderReplication(B, () -> membership, log);
        leader.start();
        leader.advance(D, 1);
        assertEquals(0, leader.committableIndex(1, 0));
        leader.advance(A, 1);
        assertEquals(1, leader.committableIndex(1, 0));
    }

    @Test
    void neitherOldOnlyNorNewOnlyMajorityCanCommitJoint(@TempDir Path root) {
        FileLogStorage log = entry(root);
        GroupMembershipConfig previous = GroupMembershipConfig.voters(Set.of(A, B, C));
        GroupMembershipConfig next = GroupMembershipConfig.voters(Set.of(B, D, E));
        GroupMembership membership = new GroupMembership(new JointMembership(previous, next), 1);
        LeaderReplication leader = new LeaderReplication(B, () -> membership, log);
        leader.start();
        leader.advance(A, 1);
        leader.advance(C, 1);
        assertEquals(0, leader.committableIndex(1, 0));
        leader.advance(D, 1);
        assertEquals(1, leader.committableIndex(1, 0));

        LeaderReplication newOnly = new LeaderReplication(B, () -> membership, log);
        newOnly.start();
        newOnly.advance(D, 1);
        newOnly.advance(E, 1);
        assertEquals(0, newOnly.committableIndex(1, 0));
        newOnly.advance(A, 1);
        assertEquals(1, newOnly.committableIndex(1, 0));
    }

    @Test
    void removedVoterAcknowledgementCannotCommitFinalConfiguration(@TempDir Path root) {
        FileLogStorage log = entry(root);
        GroupMembership membership = GroupMembership.bootstrap(
                GroupMembershipConfig.voters(Set.of(B, C)));
        LeaderReplication leader = new LeaderReplication(B, () -> membership, log);
        leader.start();
        assertEquals(null, leader.progress().get(A));
        assertEquals(0, leader.committableIndex(1, 0));
        leader.advance(C, 1);
        assertEquals(1, leader.committableIndex(1, 0));
    }

    private static FileLogStorage entry(Path root) {
        FileLogStorage log = new FileLogStorage(root, B, new GroupId("commit"));
        log.append(new LogEntry(1, 1, new byte[] {1}));
        return log;
    }
}

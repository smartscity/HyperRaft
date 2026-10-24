package io.hyperraft.runtime.replica;

import static org.junit.jupiter.api.Assertions.*;

import io.hyperraft.consensus.election.Vote;
import io.hyperraft.consensus.election.VotePhase;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.core.log.LogEntryKind;
import io.hyperraft.core.membership.model.*;
import io.hyperraft.runtime.config.ElectionConfig;
import io.hyperraft.runtime.membership.MembershipLog;
import io.hyperraft.runtime.replica.election.ReplicaElection;
import io.hyperraft.storage.log.ConfigurationCodec;
import io.hyperraft.storage.log.FileLogStorage;
import java.nio.file.Path;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Proves that retained historical voting membership cannot admit a new local lifetime.
 */
class ReplicaAdmissionTest {
    private static final NodeId A = new NodeId("A");
    private static final NodeId B = new NodeId("B");
    private static final NodeId C = new NodeId("C");
    private static final NodeId D = new NodeId("D");
    private static final GroupId GROUP = new GroupId("joining");

    @Test
    void historicalVoterCannotVoteOrCampaignUntilCommittedReadmission(@TempDir Path root) {
        var original = GroupMembershipConfig.voters(Set.of(A, B, C));
        var replacement = GroupMembershipConfig.voters(Set.of(B, C, D));
        var readmitted = new GroupMembershipConfig(replacement.voters(), Set.of(A));
        var log = new FileLogStorage(root, A, GROUP);
        var membership = new MembershipLog(log, GroupMembership.bootstrap(original));
        var admission = new ReplicaAdmission(A, 2, membership, log);
        var election = election(membership, admission);
        assertTrue(membership.current().isVoter(A));
        assertFenced(election);

        append(log, 1, new JointMembership(original, replacement));
        membership.refresh();
        log.commit(1);
        assertFenced(election);
        append(log, 2, new StableMembership(replacement));
        membership.refresh();
        log.commit(2);
        append(log, 3, new StableMembership(readmitted));
        membership.refresh();
        assertFenced(election);

        var reopened = new FileLogStorage(root, A, GROUP);
        var recovered = MembershipLog.recover(reopened, null, GroupMembership.bootstrap(original));
        var recoveredAdmission = new ReplicaAdmission(A, 2, recovered, reopened);
        var recoveredElection = election(recovered, recoveredAdmission);
        assertFenced(recoveredElection);
        reopened.commit(3);
        assertFalse(recoveredElection.joining());
        assertFalse(recoveredElection.isVoter(A));
        assertThrows(IllegalStateException.class, recoveredElection::beginPreVote);

        var promoted = GroupMembershipConfig.voters(Set.of(A, B, C, D));
        append(reopened, 4, new JointMembership(readmitted, promoted));
        recovered.refresh();
        // The preceding committed Learner admission satisfies the fence; the
        // effective Joint rule now controls voting without waiting for itself.
        assertTrue(recoveredElection.isVoter(A));
        recoveredElection.beginPreVote();
    }

    @Test
    void snapshotBaselineStillHonorsTheDurableAdmissionFloor(@TempDir Path root) {
        var old = GroupMembership.bootstrap(GroupMembershipConfig.voters(Set.of(A, B, C)));
        var log = new FileLogStorage(root, A, GROUP);
        append(log, 1, old.configuration());
        log.commit(1);
        log.compactPrefix(1, 1);
        var membership = new MembershipLog(log, old, 1);
        var admission = new ReplicaAdmission(A, 2, membership, log);
        assertFenced(election(membership, admission));

        append(log, 2, old.configuration());
        append(log, 3, old.configuration());
        log.commit(3);
        membership.refresh();
        var admitted = membership.at(3);
        membership.snapshotBaseline(admitted, 3);
        log.compactPrefix(3, 1);
        var restored = new MembershipLog(log, admitted, 3);
        assertTrue(new ReplicaAdmission(A, 2, restored, log).admitted());
    }

    private static ReplicaElection election(MembershipLog membership, ReplicaAdmission admission) {
        return new ReplicaElection(A, membership::current, new ElectionConfig(java.time.Duration.ofMillis(100),
                java.time.Duration.ofMillis(200), java.time.Duration.ofMillis(20)), admission::admitted);
    }

    private static void assertFenced(ReplicaElection election) {
        assertTrue(election.joining());
        assertFalse(election.isVoter(A));
        assertThrows(IllegalStateException.class, election::beginPreVote);
        assertFalse(election.evaluate(new Vote(1, B, 100, 1, VotePhase.ELECTION), 0, 0));
        election.follow(B);
        assertFalse(election.canAcceptTransfer(B, election.currentTerm(), 100));
        assertThrows(IllegalStateException.class, election::beginTransferElection);
    }

    private static void append(FileLogStorage log, long index, MembershipConfiguration configuration) {
        log.append(new LogEntry(index, 1, LogEntryKind.CONFIGURATION, new ConfigurationCodec().encode(configuration)));
    }
}

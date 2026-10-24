package io.hyperraft.runtime.membership;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.core.log.LogEntryKind;
import io.hyperraft.core.membership.model.GroupMembership;
import io.hyperraft.core.membership.model.GroupMembershipConfig;
import io.hyperraft.core.membership.model.JointMembership;
import io.hyperraft.core.membership.model.MembershipConfiguration;
import io.hyperraft.core.membership.model.StableMembership;
import io.hyperraft.storage.log.ConfigurationCodec;
import io.hyperraft.storage.log.FileLogStorage;
import io.hyperraft.storage.snapshot.FileSnapshotStorage;
import io.hyperraft.storage.snapshot.SnapshotDescriptor;
import java.nio.file.Path;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Verifies effective configuration on durable append, truncate, and compaction. */
class MembershipLogTest {
    private static final NodeId A = new NodeId("A");
    private static final NodeId B = new NodeId("B");
    private static final NodeId C = new NodeId("C");
    private static final NodeId D = new NodeId("D");

    @Test
    void installChecksCompactedMembershipBeforePublicationAndCanRetry(@TempDir Path root) {
        GroupId group = new GroupId("install-membership-boundary");
        var bootstrap = GroupMembership.bootstrap(GroupMembershipConfig.voters(Set.of(A, B, C)));
        var log = new FileLogStorage(root, A, group);
        append(log, 1, new StableMembership(new GroupMembershipConfig(Set.of(A, B, C), Set.of(D))));
        log.commit(1);
        var membership = new MembershipLog(log, bootstrap);
        var checkpoint = membership.current();
        var local = new FileSnapshotStorage(root, A, group);
        var previous = local.save(1, 1, out -> out.write(1), checkpoint);
        membership.snapshotBaseline(checkpoint, 1);
        log.compactPrefix(1, 1);
        log.append(new LogEntry(2, 1, new byte[] {2}));
        var donor = new FileSnapshotStorage(root, B, group);
        var correct = donor.save(2, 1, out -> out.write(2), checkpoint);
        var wrong = new SnapshotDescriptor(correct.snapshot(), correct.payloadLength(), bootstrap);

        try (var incoming = local.beginInstall(wrong)) {
            incoming.append(0, new byte[] {2});
            assertThrows(IllegalStateException.class, () -> membership.validateSnapshot(wrong));
        }
        assertEquals(previous, local.latest().orElseThrow());
        assertEquals(1, log.boundaryIndex());
        assertEquals(checkpoint, membership.current());
        assertThrows(IllegalStateException.class, () -> membership.validateSnapshot(
                new SnapshotDescriptor(correct.snapshot(), correct.payloadLength())));

        try (var incoming = local.beginInstall(correct)) {
            incoming.append(0, new byte[] {2});
            membership.validateSnapshot(correct);
            incoming.finish();
        }
        log.installSnapshot(2, 1);
        membership.installedBaseline(checkpoint, 2);
        assertEquals(correct, local.latest().orElseThrow());
        assertEquals(checkpoint, MembershipLog.recover(
                new FileLogStorage(root, A, group), local, bootstrap).current());
    }

    @Test
    void checkpointCannotClaimDataIndexButUnknownRemoteHistoryRemainsInstallable(@TempDir Path root) {
        GroupId group = new GroupId("snapshot-evidence");
        var bootstrap = GroupMembership.bootstrap(GroupMembershipConfig.voters(Set.of(A, B, C)));
        var log = new FileLogStorage(root, A, group);
        log.append(new LogEntry(1, 1, new byte[] {1}));
        var snapshots = new FileSnapshotStorage(root, B, group);
        var invented = new GroupMembership(bootstrap.configuration(), 1);
        var descriptor = snapshots.save(1, 1, out -> out.write(1), invented);
        assertThrows(IllegalStateException.class,
                () -> MembershipLog.validateRetainedSnapshot(log, descriptor));
        var remote = snapshots.save(2, 2, out -> out.write(2), invented);
        assertDoesNotThrow(() -> MembershipLog.validateRetainedSnapshot(log, remote));
        assertDoesNotThrow(() -> new MembershipLog(log, bootstrap).validateSnapshot(remote));
    }

    @Test
    void jointActivationTruncationAndSnapshotBoundary(@TempDir Path root) {
        FileLogStorage log = new FileLogStorage(root, A, new GroupId("membership"));
        GroupMembershipConfig original = GroupMembershipConfig.voters(Set.of(A, B, C));
        GroupMembership bootstrap = GroupMembership.bootstrap(original);
        MembershipLog membership = new MembershipLog(log, bootstrap);
        GroupMembershipConfig withLearner = new GroupMembershipConfig(Set.of(A, B, C), Set.of(D));
        GroupMembershipConfig promoted = GroupMembershipConfig.voters(Set.of(A, B, C, D));
        append(log, 1, new StableMembership(withLearner));
        assertEquals(1, membership.refresh().configurationLogIndex());
        assertFalse(membership.current().isVoter(D));

        append(log, 2, new JointMembership(withLearner, promoted));
        GroupMembership joint = membership.refresh();
        assertEquals(2, joint.configurationLogIndex());
        assertFalse(joint.hasQuorum(Set.of(A, C)));
        assertTrue(joint.hasQuorum(Set.of(A, B, D)));
        append(log, 3, new StableMembership(promoted));
        assertTrue(membership.refresh().isVoter(D));

        log.truncateSuffix(2);
        assertEquals(joint, membership.refresh());
        log.commit(2);
        membership.snapshotBaseline(joint, 2);
        log.compactPrefix(2, 1);
        assertEquals(joint, membership.refresh());
        MembershipLog restarted = new MembershipLog(log, joint, 2);
        assertEquals(joint, restarted.current());
        append(log, 3, new StableMembership(promoted));
        assertEquals(3, restarted.refresh().configurationLogIndex());
    }

    @Test
    void directVoterChangeCannotBypassJoint(@TempDir Path root) {
        FileLogStorage log = new FileLogStorage(root, A, new GroupId("invalid"));
        GroupMembership bootstrap = GroupMembership.bootstrap(
                GroupMembershipConfig.voters(Set.of(A, B, C)));
        MembershipLog membership = new MembershipLog(log, bootstrap);
        append(log, 1, new StableMembership(GroupMembershipConfig.voters(Set.of(A, B))));
        assertThrows(IllegalStateException.class, membership::refresh);
        assertEquals(bootstrap, membership.current());
    }

    @Test
    void restartFromUncommittedJointUsesTheEffectiveJointRule(@TempDir Path root) {
        GroupId group = new GroupId("joint-restart");
        FileLogStorage log = new FileLogStorage(root, A, group);
        GroupMembershipConfig previous = GroupMembershipConfig.voters(Set.of(A, B, C));
        GroupMembershipConfig next = GroupMembershipConfig.voters(Set.of(B, C, D));
        GroupMembership bootstrap = GroupMembership.bootstrap(previous);
        append(log, 1, new JointMembership(previous, next));
        assertEquals(0, log.commitIndex());

        MembershipLog recovered = MembershipLog.recover(
                new FileLogStorage(root, A, group), null, bootstrap);
        assertTrue(recovered.current().configuration() instanceof JointMembership);
        assertFalse(recovered.current().hasQuorum(Set.of(A, B)));
        assertFalse(recovered.current().hasQuorum(Set.of(C, D)));
        assertTrue(recovered.current().hasQuorum(Set.of(B, C)));
    }

    @Test
    void compactedConfigurationRecoversWithUncommittedSuffixAndConflictReplay(@TempDir Path root) {
        GroupId group = new GroupId("snapshot-membership-replay");
        var original = GroupMembershipConfig.voters(Set.of(A, B, C));
        var withLearner = new GroupMembershipConfig(Set.of(A, B, C), Set.of(D));
        var next = new GroupMembershipConfig(Set.of(A, B, D), Set.of(C));
        var bootstrap = GroupMembership.bootstrap(original);
        var snapshots = new FileSnapshotStorage(root, A, group);
        {
            var log = new FileLogStorage(root, A, group);
            append(log, 1, new StableMembership(withLearner));
            log.append(new LogEntry(2, 1, new byte[] {2}));
            log.commit(2);
            var owner = new MembershipLog(log, bootstrap);
            var baseline = owner.at(2);
            snapshots.save(2, 1, out -> out.write(2), baseline);
            owner.snapshotBaseline(baseline, 2);
            log.compactPrefix(2, 1);
            append(log, 3, new JointMembership(withLearner, next));
            assertEquals(3, owner.refresh().configurationLogIndex());
            assertEquals(2, log.commitIndex());
        }
        {
            var log = new FileLogStorage(root, A, group);
            var owner = MembershipLog.recover(log, snapshots, bootstrap);
            assertTrue(owner.current().configuration() instanceof JointMembership);
            assertEquals(3, owner.current().configurationLogIndex());
            // A new Leader replaces the conflicting uncommitted configuration.
            log.truncateSuffix(2);
            var restored = owner.refresh();
            assertEquals(1, restored.configurationLogIndex());
            assertTrue(restored.isLearner(D));
            assertFalse(restored.isVoter(D));
            log.append(new LogEntry(3, 2, LogEntryKind.CONFIGURATION,
                    new ConfigurationCodec().encode(new StableMembership(original))));
            log.commit(3);
            assertEquals(GroupMembership.bootstrap(original).configuration(),
                    owner.refresh().configuration());
        }
        {
            var log = new FileLogStorage(root, A, group);
            var recovered = MembershipLog.recover(log, snapshots, bootstrap).current();
            assertEquals(3, recovered.configurationLogIndex());
            assertFalse(recovered.contains(D));
            assertEquals(3, log.commitIndex());
        }
    }

    private static void append(FileLogStorage log, long index,
                               MembershipConfiguration configuration) {
        log.append(new LogEntry(index, 1, LogEntryKind.CONFIGURATION,
                new ConfigurationCodec().encode(configuration)));
    }
}

package io.hyperraft.runtime.recovery;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.core.log.LogEntryKind;
import io.hyperraft.core.membership.model.GroupMembership;
import io.hyperraft.core.membership.model.GroupMembershipConfig;
import io.hyperraft.core.membership.model.StableMembership;
import io.hyperraft.core.membership.model.JointMembership;
import io.hyperraft.runtime.membership.MembershipLog;
import io.hyperraft.core.command.Command;
import io.hyperraft.core.query.Query;
import io.hyperraft.core.snapshot.SnapshotImage;
import io.hyperraft.core.state.SnapshotStateMachine;
import io.hyperraft.runtime.recovery.RecoveryFailure.Reason;
import io.hyperraft.runtime.state.CommandDecodeFailure;
import io.hyperraft.storage.election.ElectionMetadata;
import io.hyperraft.storage.election.ElectionMetadataStorage;
import io.hyperraft.storage.election.FileElectionMetadataStorage;
import io.hyperraft.storage.file.ReplicaStorageDirectory;
import io.hyperraft.storage.file.StorageIoFailure;
import io.hyperraft.storage.log.FileLogStorage;
import io.hyperraft.storage.log.ConfigurationCodec;
import io.hyperraft.storage.log.LogStorage;
import io.hyperraft.storage.snapshot.FileSnapshotStorage;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Exercises durable replay and explicit startup failure without a live protocol worker. */
class ReplicaRecoveryTest {
    private static final NodeId NODE = new NodeId("node-a");
    private static final GroupId GROUP = new GroupId("counter");

    @Test
    void legacySnapshotCannotEraseARetainedConfiguration(@TempDir Path root) {
        assertConflictingSnapshotRejectedBeforeCompaction(root, null);
    }

    @Test
    void snapshotMembershipMustMatchRetainedConfiguration(@TempDir Path root) {
        var wrong = GroupMembership.bootstrap(GroupMembershipConfig.voters(Set.of(NODE)));
        assertConflictingSnapshotRejectedBeforeCompaction(root, wrong);
    }

    @Test
    void matchingJointSnapshotRetainsUncommittedStableSuffixAndCanRollItBack(@TempDir Path root) {
        var before = GroupMembershipConfig.voters(Set.of(NODE, new NodeId("b")));
        var after = GroupMembershipConfig.voters(Set.of(NODE, new NodeId("c")));
        var joint = new GroupMembership(new JointMembership(before, after), 1);
        var codec = new ConfigurationCodec();
        var log = new FileLogStorage(root, NODE, GROUP);
        log.append(new LogEntry(1, 1, LogEntryKind.CONFIGURATION, codec.encode(joint.configuration())));
        log.append(entry(2, 7));
        log.commit(2);
        log.append(new LogEntry(3, 2, LogEntryKind.CONFIGURATION, codec.encode(new StableMembership(after))));
        metadata(root).save(new ElectionMetadata(2, null));
        var snapshots = new FileSnapshotStorage(root, NODE, GROUP);
        snapshots.save(2, 1, new ValueImage(7), joint);
        var state = new SnapshotCounter();

        var recovered = ReplicaRecovery.recover(metadata(root), log,
                entry -> state.value += entry.payload()[0], snapshots, state);
        var membership = MembershipLog.recover(log, snapshots, GroupMembership.bootstrap(before));
        assertEquals(7, state.value);
        assertEquals(2, recovered.appliedIndex());
        assertEquals(2, recovered.commitIndex());
        assertEquals(3, recovered.lastIndex());
        assertEquals(new GroupMembership(new StableMembership(after), 3), membership.current());
        log.truncateSuffix(2);
        assertEquals(joint, membership.refresh());
        assertEquals(joint, MembershipLog.recover(
                new FileLogStorage(root, NODE, GROUP), snapshots,
                GroupMembership.bootstrap(before)).current());
    }

    private static void assertConflictingSnapshotRejectedBeforeCompaction(
            Path root, GroupMembership snapshotMembership) {
        var log = new FileLogStorage(root, NODE, GROUP);
        var members = new StableMembership(new GroupMembershipConfig(
                Set.of(NODE), Set.of(new NodeId("learner"))));
        log.append(new LogEntry(1, 1, LogEntryKind.CONFIGURATION,
                new ConfigurationCodec().encode(members)));
        log.append(entry(2, 2));
        log.commit(2);
        metadata(root).save(new ElectionMetadata(1, null));
        var snapshots = new FileSnapshotStorage(root, NODE, GROUP);
        snapshots.save(2, 1, new ValueImage(2), snapshotMembership);
        var state = new SnapshotCounter();

        RecoveryFailure failure = assertThrows(RecoveryFailure.class,
                () -> ReplicaRecovery.recover(metadata(root), log,
                        entry -> state.value += entry.payload()[0], snapshots, state));
        assertEquals(Reason.MEMBERSHIP_CORRUPTION, failure.reason());
        assertEquals(0, log.boundaryIndex());
        assertTrue(log.entry(1).isPresent(), "validation must retain the configuration evidence");
        assertEquals(0, state.value, "invalid metadata must not restore application state");
    }

    @Test
    void publishedSnapshotBeforeCompactionReconcilesAndReplaysCommittedTail(
            @TempDir Path root) {
        FileLogStorage log = new FileLogStorage(root, NODE, GROUP);
        log.append(List.of(entry(1, 1), entry(2, 2), entry(3, 3), entry(4, 40)));
        log.commit(3);
        metadata(root).save(new ElectionMetadata(1, null));
        FileSnapshotStorage snapshots = new FileSnapshotStorage(root, NODE, GROUP);
        snapshots.save(1, 1, new ValueImage(1));

        SnapshotCounter state = new SnapshotCounter();
        RecoveryResult result = ReplicaRecovery.recover(metadata(root),
                new FileLogStorage(root, NODE, GROUP),
                entry -> state.value += entry.payload()[0], snapshots, state);

        assertEquals(6, state.value);
        assertEquals(3, result.appliedIndex());
        assertEquals(3, result.commitIndex());
        assertEquals(4, result.lastIndex());
        FileLogStorage reconciled = new FileLogStorage(root, NODE, GROUP);
        assertEquals(1, reconciled.boundaryIndex());
        assertEquals(1, reconciled.term(1));
        assertEquals(40, reconciled.entry(4).orElseThrow().payload()[0]);
    }

    @Test
    void durableCommittedPrefixReplaysInOrderAndTailNeverApplies(@TempDir Path root) {
        FileLogStorage log = new FileLogStorage(root, NODE, GROUP);
        log.append(List.of(entry(1, 1), entry(2, 2), entry(3, 3), entry(4, 40)));
        log.commit(3);
        metadata(root).save(new ElectionMetadata(1, NODE));

        for (int restart = 0; restart < 3; restart++) {
            List<Integer> applied = new ArrayList<>();
            RecoveryResult recovered =
                    ReplicaRecovery.recover(metadata(root), new FileLogStorage(root, NODE, GROUP),
                            entry -> applied.add((int) entry.payload()[0]));
            assertEquals(List.of(1, 2, 3), applied);
            assertEquals(4, recovered.lastIndex());
            assertEquals(3, recovered.commitIndex());
            assertEquals(3, recovered.appliedIndex());
            assertEquals(NODE, recovered.election().votedFor());
        }
    }

    @Test
    void durableCommitBeforeApplyReplaysIntoFreshState(@TempDir Path root) {
        FileLogStorage log = new FileLogStorage(root, NODE, GROUP);
        log.append(List.of(entry(1, 5), new LogEntry(2, 1, LogEntryKind.NO_OP, new byte[0])));
        log.commit(2);
        metadata(root).save(new ElectionMetadata(1, null));
        List<Integer> applied = new ArrayList<>();

        RecoveryResult result =
                ReplicaRecovery.recover(metadata(root), new FileLogStorage(root, NODE, GROUP),
                        entry -> applied.add((int) entry.payload()[0]));

        assertEquals(List.of(5), applied);
        assertEquals(2, result.appliedIndex());
    }

    @Test
    void missingCommittedEntryAndUnsafeBoundaryFailClosed(@TempDir Path root) {
        FileLogStorage log = new FileLogStorage(root, NODE, GROUP);
        log.append(entry(1, 1));
        log.commit(1);
        metadata(root).save(new ElectionMetadata(1, null));

        RecoveryFailure missing = assertThrows(RecoveryFailure.class,
                () -> ReplicaRecovery.recover(metadata(root), new FaultLog(log, true, false),
                        entry -> {}));
        assertEquals(Reason.MISSING_COMMITTED_ENTRY, missing.reason());
        assertEquals(1, missing.index());

        RecoveryFailure boundary = assertThrows(RecoveryFailure.class,
                () -> ReplicaRecovery.recover(metadata(root), new FaultLog(log, false, true),
                        entry -> {}));
        assertEquals(Reason.UNSAFE_COMMITTED_BOUNDARY, boundary.reason());
    }

    @Test
    void decodeAndStateReplayFailuresRetainTypedPosition(@TempDir Path root) {
        FileLogStorage log = new FileLogStorage(root, NODE, GROUP);
        log.append(entry(1, 1));
        log.commit(1);
        metadata(root).save(new ElectionMetadata(1, null));

        RecoveryFailure decode = assertThrows(RecoveryFailure.class,
                () -> ReplicaRecovery.recover(metadata(root), log,
                        entry -> { throw new CommandDecodeFailure(new IllegalArgumentException()); }));
        assertEquals(Reason.COMMAND_DECODE_FAILURE, decode.reason());
        assertEquals(1, decode.index());

        RecoveryFailure apply = assertThrows(RecoveryFailure.class,
                () -> ReplicaRecovery.recover(metadata(root), log,
                        entry -> { throw new IllegalStateException("business failure"); }));
        assertEquals(Reason.STATE_REPLAY_FAILURE, apply.reason());
        assertEquals(1, apply.index());
    }

    @Test
    void corruptMetadataAndStorageIoAreDistinct(@TempDir Path root) throws Exception {
        Path file = ReplicaStorageDirectory.at(root, NODE, GROUP).path()
                .resolve("election.metadata");
        Files.createDirectories(file.getParent());
        Files.write(file, new byte[] {1, 2, 3});
        FileLogStorage log = new FileLogStorage(root, NODE, GROUP);
        RecoveryFailure corruption = assertThrows(RecoveryFailure.class,
                () -> ReplicaRecovery.recover(metadata(root), log, entry -> {}));
        assertEquals(Reason.METADATA_CORRUPTION, corruption.reason());

        ElectionMetadataStorage broken = new ElectionMetadataStorage() {
            @Override
            public ElectionMetadata load() {
                throw new StorageIoFailure("test read failure", new java.io.IOException());
            }

            @Override
            public void save(ElectionMetadata value) {
                throw new UnsupportedOperationException();
            }
        };
        RecoveryFailure io = assertThrows(RecoveryFailure.class,
                () -> ReplicaRecovery.recover(broken, log, entry -> {}));
        assertEquals(Reason.STORAGE_IO_FAILURE, io.reason());
    }

    @Test
    void leftoverTemporaryImageIsIgnoredAtCrashBoundary(@TempDir Path root)
            throws Exception {
        FileLogStorage log = new FileLogStorage(root, NODE, GROUP);
        log.append(entry(1, 1));
        log.commit(1);
        metadata(root).save(new ElectionMetadata(1, NODE));
        Path directory = ReplicaStorageDirectory.at(root, NODE, GROUP).path();
        Files.write(directory.resolve("log.data.tmp"), new byte[] {9, 9, 9});
        Files.write(directory.resolve("election.metadata.tmp"), new byte[] {8, 8});

        List<Integer> applied = new ArrayList<>();
        RecoveryResult recovered = ReplicaRecovery.recover(metadata(root),
                new FileLogStorage(root, NODE, GROUP),
                entry -> applied.add((int) entry.payload()[0]));
        assertEquals(List.of(1), applied);
        assertEquals(1, recovered.commitIndex());
        assertEquals(NODE, recovered.election().votedFor());
    }

    private static LogEntry entry(long index, int value) {
        return new LogEntry(index, 1, new byte[] {(byte) value});
    }

    private static FileElectionMetadataStorage metadata(Path root) {
        return new FileElectionMetadataStorage(root, NODE, GROUP);
    }

    private record FaultLog(LogStorage delegate, boolean missing, boolean unsafe)
            implements LogStorage {
        @Override
        public void append(LogEntry entry) {
            delegate.append(entry);
        }

        @Override
        public void append(List<LogEntry> entries) {
            delegate.append(entries);
        }

        @Override
        public Optional<LogEntry> entry(long index) {
            return missing ? Optional.empty() : delegate.entry(index);
        }

        @Override
        public List<LogEntry> entries(long fromInclusive, long toInclusive) {
            return delegate.entries(fromInclusive, toInclusive);
        }

        @Override
        public long lastIndex() {
            return delegate.lastIndex();
        }

        @Override
        public long lastTerm() {
            return delegate.lastTerm();
        }

        @Override
        public long commitIndex() {
            return unsafe ? delegate.lastIndex() + 1 : delegate.commitIndex();
        }

        @Override
        public void truncateSuffix(long index) {
            delegate.truncateSuffix(index);
        }

        @Override
        public void commit(long index) {
            delegate.commit(index);
        }

        @Override
        public void replaceSuffix(long index, List<LogEntry> replacement, long committed) {
            delegate.replaceSuffix(index, replacement, committed);
        }
    }

    private record ValueImage(int value) implements SnapshotImage {
        @Override
        public void writeTo(java.io.OutputStream destination) throws IOException {
            new DataOutputStream(destination).writeInt(value);
        }
    }

    private static final class SnapshotCounter implements SnapshotStateMachine {
        private int value;

        @Override
        @SuppressWarnings("unchecked")
        public <R> R apply(Command<R> command) {
            throw new UnsupportedOperationException();
        }

        @Override
        public <R> R query(Query<R> query) {
            throw new UnsupportedOperationException();
        }

        @Override
        public SnapshotImage capture() {
            return new ValueImage(value);
        }

        @Override
        public SnapshotImage readSnapshot(InputStream source) throws IOException {
            return new ValueImage(new DataInputStream(source).readInt());
        }

        @Override
        public void restore(SnapshotImage image) {
            value = ((ValueImage) image).value();
        }
    }
}

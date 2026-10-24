package io.hyperraft.runtime.recovery;

import io.hyperraft.core.log.LogEntry;
import io.hyperraft.core.log.LogEntryKind;
import io.hyperraft.core.snapshot.SnapshotImage;
import io.hyperraft.core.state.SnapshotStateMachine;
import io.hyperraft.observability.metric.RecoveryObservation;
import io.hyperraft.observability.metric.RecoveryObservation.Failure;
import io.hyperraft.runtime.recovery.RecoveryFailure.Reason;
import io.hyperraft.runtime.state.CommandDecodeFailure;
import io.hyperraft.runtime.state.CommittedEntryApplier;
import io.hyperraft.runtime.membership.MembershipLog;
import io.hyperraft.storage.election.ElectionMetadata;
import io.hyperraft.storage.election.ElectionMetadataStorage;
import io.hyperraft.storage.file.StorageIoFailure;
import io.hyperraft.storage.log.LogStorage;
import io.hyperraft.storage.snapshot.SnapshotDescriptor;
import io.hyperraft.storage.snapshot.SnapshotFailure;
import io.hyperraft.storage.snapshot.SnapshotReader;
import io.hyperraft.storage.snapshot.SnapshotStorage;

import java.io.InputStream;
import java.util.Objects;

/**
 * Validates one Group's stable state and replays its committed prefix in order.
 *
 * <p>Call only during Server assembly with a fresh StateMachine, before State
 * stripes and protocol ingress start. The persisted uncommitted suffix is
 * validated but never passed to the business applier.
 */
public final class ReplicaRecovery {
    private ReplicaRecovery() {}

    public static RecoveryResult recover(
            ElectionMetadataStorage metadataStorage,
            LogStorage log,
            CommittedEntryApplier applier) {
        return recover(metadataStorage, log, applier, null, null);
    }

    /**
     * Restores a validated Snapshot before replaying only its committed tail.
     *
     * <p>The caller supplies a fresh StateMachine and invokes this before State
     * workers or protocol ingress start. A published Snapshot may precede log
     * compaction after a crash; reconciliation is durable before replay.
     */
    public static RecoveryResult recover(
            ElectionMetadataStorage metadataStorage,
            LogStorage log,
            CommittedEntryApplier applier,
            SnapshotStorage snapshots,
            SnapshotStateMachine machine) {
        return recover(metadataStorage, log, applier, snapshots, machine,
                RecoveryObservation.disabled());
    }

    /**
     * Observes actual replay and terminal recovery outcome at the recovery owner.
     */
    public static RecoveryResult recover(
            ElectionMetadataStorage metadataStorage,
            LogStorage log,
            CommittedEntryApplier applier,
            SnapshotStorage snapshots,
            SnapshotStateMachine machine,
            RecoveryObservation observation) {
        Objects.requireNonNull(observation, "observation");
        long started = System.nanoTime();
        try {
            RecoveryResult result = recoverOwned(metadataStorage, log, applier,
                    snapshots, machine, observation);
            observation.completed(System.nanoTime() - started);
            return result;
        } catch (RuntimeException failure) {
            if (failure instanceof RecoveryFailure recovery
                    && recovery.reason() == RecoveryFailure.Reason.LOG_CORRUPTION) {
                observation.logCorrupted();
            }
            observation.failed(classify(failure), System.nanoTime() - started);
            throw failure;
        }
    }

    private static Failure classify(RuntimeException failure) {
        if (!(failure instanceof RecoveryFailure recovery)) {
            return Failure.INTERNAL;
        }
        return switch (recovery.reason()) {
            case STORAGE_IO_FAILURE -> Failure.STORAGE_IO;
            case COMMAND_DECODE_FAILURE, STATE_REPLAY_FAILURE,
                    SNAPSHOT_RESTORE_FAILURE -> Failure.INTERNAL;
            default -> Failure.CORRUPTION;
        };
    }

    private static RecoveryResult recoverOwned(
            ElectionMetadataStorage metadataStorage,
            LogStorage log,
            CommittedEntryApplier applier,
            SnapshotStorage snapshots,
            SnapshotStateMachine machine,
            RecoveryObservation observation) {
        Objects.requireNonNull(metadataStorage, "metadataStorage");
        Objects.requireNonNull(log, "log");
        Objects.requireNonNull(applier, "applier");
        ElectionMetadata election = loadElection(metadataStorage);
        long snapshotIndex = restoreSnapshot(log, snapshots, machine);
        long lastIndex;
        long lastTerm;
        long committed;
        try {
            lastIndex = log.lastIndex();
            lastTerm = log.lastTerm();
            committed = log.commitIndex();
        } catch (StorageIoFailure failure) {
            throw new RecoveryFailure(Reason.STORAGE_IO_FAILURE, 0, failure);
        } catch (RuntimeException failure) {
            throw new RecoveryFailure(Reason.LOG_CORRUPTION, 0, failure);
        }
        if (lastIndex < snapshotIndex || committed < snapshotIndex || committed > lastIndex) {
            throw new RecoveryFailure(Reason.UNSAFE_COMMITTED_BOUNDARY, 0);
        }
        long previousTerm = log.boundaryTerm();
        long applied = snapshotIndex;
        for (long index = log.firstRetainedIndex(); index <= lastIndex; index++) {
            LogEntry entry = readEntry(log, index, committed);
            if (entry.term() < previousTerm || entry.index() != index) {
                throw new RecoveryFailure(Reason.LOG_CORRUPTION, index);
            }
            previousTerm = entry.term();
            if (index <= committed) {
                replay(applier, entry);
                if (entry.kind() == LogEntryKind.DATA) {
                    observation.replayed(entry.payloadLength());
                }
                applied = index;
            }
        }
        if (previousTerm != lastTerm || election.currentTerm() < lastTerm) {
            throw new RecoveryFailure(Reason.LOG_CORRUPTION, lastIndex);
        }
        return new RecoveryResult(election, lastIndex, lastTerm, committed, applied);
    }

    private static long restoreSnapshot(
            LogStorage log, SnapshotStorage snapshots, SnapshotStateMachine machine) {
        if (snapshots == null) {
            if (log.boundaryIndex() != 0) {
                throw new RecoveryFailure(Reason.SNAPSHOT_BOUNDARY_CONFLICT, log.boundaryIndex());
            }
            return 0;
        }
        SnapshotDescriptor descriptor;
        try {
            descriptor = snapshots.latest().orElse(null);
        } catch (SnapshotFailure failure) {
            throw new RecoveryFailure(Reason.SNAPSHOT_CORRUPTION, 0, failure);
        }
        if (descriptor == null) {
            if (log.boundaryIndex() != 0) {
                throw new RecoveryFailure(Reason.SNAPSHOT_BOUNDARY_CONFLICT, log.boundaryIndex());
            }
            return 0;
        }
        long index = descriptor.snapshot().lastIncludedIndex();
        long term = descriptor.snapshot().lastIncludedTerm();
        if (machine == null) {
            throw new RecoveryFailure(Reason.SNAPSHOT_RESTORE_FAILURE, index);
        }
        try {
            MembershipLog.validateRetainedSnapshot(log, descriptor);
        } catch (StorageIoFailure failure) {
            throw new RecoveryFailure(Reason.STORAGE_IO_FAILURE, index, failure);
        } catch (RuntimeException failure) {
            throw new RecoveryFailure(Reason.MEMBERSHIP_CORRUPTION, index, failure);
        }
        try {
            if (log.boundaryIndex() > index
                    || (log.boundaryIndex() == index && log.boundaryTerm() != term)) {
                throw new RecoveryFailure(Reason.SNAPSHOT_BOUNDARY_CONFLICT, index);
            }
            if (log.boundaryIndex() < index) {
                log.installSnapshot(index, term);
            }
        } catch (RecoveryFailure failure) {
            throw failure;
        } catch (RuntimeException failure) {
            throw new RecoveryFailure(Reason.SNAPSHOT_BOUNDARY_CONFLICT, index, failure);
        }
        try (SnapshotReader reader = snapshots.open(descriptor);
                InputStream input = reader.stream();
                SnapshotImage image = machine.readSnapshot(input)) {
            machine.restore(image);
        } catch (Throwable failure) {
            throw new RecoveryFailure(Reason.SNAPSHOT_RESTORE_FAILURE, index, failure);
        }
        return index;
    }

    private static ElectionMetadata loadElection(ElectionMetadataStorage storage) {
        try {
            return Objects.requireNonNull(storage.load(), "election metadata");
        } catch (StorageIoFailure failure) {
            throw new RecoveryFailure(Reason.STORAGE_IO_FAILURE, 0, failure);
        } catch (RuntimeException failure) {
            throw new RecoveryFailure(Reason.METADATA_CORRUPTION, 0, failure);
        }
    }

    private static LogEntry readEntry(LogStorage log, long index, long committed) {
        try {
            return log.entry(index)
                    .orElseThrow(
                            () -> new RecoveryFailure(
                                    index <= committed
                                            ? Reason.MISSING_COMMITTED_ENTRY
                                            : Reason.LOG_CORRUPTION,
                                    index));
        } catch (RecoveryFailure failure) {
            throw failure;
        } catch (StorageIoFailure failure) {
            throw new RecoveryFailure(Reason.STORAGE_IO_FAILURE, index, failure);
        } catch (RuntimeException failure) {
            throw new RecoveryFailure(Reason.LOG_CORRUPTION, index, failure);
        }
    }

    private static void replay(CommittedEntryApplier applier, LogEntry entry) {
        if (entry.kind() != LogEntryKind.DATA) {
            return;
        }
        try {
            applier.apply(entry);
        } catch (CommandDecodeFailure failure) {
            throw new RecoveryFailure(Reason.COMMAND_DECODE_FAILURE, entry.index(), failure);
        } catch (Throwable failure) {
            throw new RecoveryFailure(Reason.STATE_REPLAY_FAILURE, entry.index(), failure);
        }
    }
}

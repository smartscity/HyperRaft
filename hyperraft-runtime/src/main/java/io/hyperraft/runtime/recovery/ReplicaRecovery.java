package io.hyperraft.runtime.recovery;

import io.hyperraft.core.log.LogEntry;
import io.hyperraft.core.log.LogEntryKind;
import io.hyperraft.runtime.recovery.RecoveryFailure.Reason;
import io.hyperraft.runtime.state.CommandDecodeFailure;
import io.hyperraft.runtime.state.CommittedEntryApplier;
import io.hyperraft.storage.election.ElectionMetadata;
import io.hyperraft.storage.election.ElectionMetadataStorage;
import io.hyperraft.storage.file.StorageIoFailure;
import io.hyperraft.storage.log.LogStorage;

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
        Objects.requireNonNull(metadataStorage, "metadataStorage");
        Objects.requireNonNull(log, "log");
        Objects.requireNonNull(applier, "applier");
        ElectionMetadata election = loadElection(metadataStorage);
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
        if (lastIndex < 0 || committed < 0 || committed > lastIndex) {
            throw new RecoveryFailure(Reason.UNSAFE_COMMITTED_BOUNDARY, 0);
        }
        long previousTerm = 0;
        long applied = 0;
        for (long index = 1; index <= lastIndex; index++) {
            LogEntry entry = readEntry(log, index, committed);
            if (entry.term() < previousTerm || entry.index() != index) {
                throw new RecoveryFailure(Reason.LOG_CORRUPTION, index);
            }
            previousTerm = entry.term();
            if (index <= committed) {
                replay(applier, entry);
                applied = index;
            }
        }
        if (previousTerm != lastTerm || election.currentTerm() < lastTerm) {
            throw new RecoveryFailure(Reason.LOG_CORRUPTION, lastIndex);
        }
        return new RecoveryResult(election, lastIndex, lastTerm, committed, applied);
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
        if (entry.kind() == LogEntryKind.NO_OP) {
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

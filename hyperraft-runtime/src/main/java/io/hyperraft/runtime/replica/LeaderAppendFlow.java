package io.hyperraft.runtime.replica;

import io.hyperraft.consensus.leadership.ReplicaRole;
import io.hyperraft.observability.WriteTimeline.Stage;
import io.hyperraft.observability.metric.AppendBytesObservation;
import io.hyperraft.runtime.failure.RuntimeFailure;
import java.util.List;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

/**
 * Orders Leader reservations, peer sends and local durable receipts. The
 * dispatcher may reserve one successor during a commit of the durable tail.
 */
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
final class LeaderAppendFlow {
    private final LeaderWriteAdmission admission;
    private final ReplicaStorage storage;
    private final LeaderReplicationFlow replication;
    private final ReplicaWriteTimeline timeline;
    private final AppendBytesObservation bytes;
    private final LeaderAppendOpportunity opportunity;
    private LeaderAppendBatch staged;

    /**
     * Admits only current-term writes. A queued reservation cannot share its
     * positions with another operation or cross a control transition.
     */
    void append(List<ReplicaInbox.Append> admitted) {
        var requests = admission.eligible(admitted);
        if (!requests.isEmpty()) {
            reserve(requests, 0);
        }
    }

    private void reserve(List<ReplicaInbox.Append> requests, long qualifiedTail) {
        if (staged != null || (storage.busy() && !storage.permitsReservation())) {
            throw new IllegalStateException("append reservation outside storage order");
        }
        var batch = LeaderAppendBatch.reserve(requests, storage.log().lastIndex(),
                admission.election().currentTerm(), bytes);
        timeline.record(Stage.RESERVED, batch.entries());
        AppendReplicationPlan sends;
        try {
            sends = replication.prepareAppend(batch.entries());
        } catch (RuntimeException | Error failure) {
            batch.release().run();
            throw failure;
        }
        if (storage.permitsReservation()) {
            staged = batch;
        } else {
            submit(batch, qualifiedTail);
        }
        try {
            replication.sendAppend(sends);
        } catch (RuntimeFailure failure) {
            // An earlier peer offer may have succeeded before this synchronous failure.
            throw new IllegalStateException("replicated append outcome is unknown", failure);
        }
    }

    /**
     * Avoids opening a second reservation or admitting on failed Apply.
     */
    boolean stage() {
        return canTakeSuccessor() && opportunity.tryTake(-1, this::append);
    }

    /**
     * Gives an already queued full successor one chance to carry the commit.
     * The inbox keeps mismatched terms for ordinary admission. Any synchronous
     * failure must settle the predecessor before the inbox rejects the successor.
     */
    private boolean combine(LeaderAppendBatch predecessor, long qualifiedTail) {
        if (!canTakeSuccessor()) {
            return false;
        }
        return opportunity.tryTake(admission.election().currentTerm(), requests -> {
            try {
                reserve(requests, qualifiedTail);
            } catch (RuntimeException | Error failure) {
                predecessor.fail(failure);
                throw failure;
            }
        });
    }

    private boolean canTakeSuccessor() {
        return staged == null && !replication.waitingForStorage() && admission.rejection() == null;
    }

    /**
     * Resumes a previously sent batch before any mutation of its prefix.
     * A mismatch must stop the replica, never recycle the sent indices.
     */
    boolean resume() {
        if (staged == null) {
            return false;
        }
        var first = staged.entries().getFirst();
        if (admission.election().role() != ReplicaRole.LEADER
                || admission.election().currentTerm() != first.term()
                || storage.log().lastIndex() != first.index() - 1
                || storage.log().commitIndex() != first.index() - 1) {
            throw new IllegalStateException("reserved append lost its committed prefix");
        }
        var batch = staged;
        staged = null;
        try {
            submit(batch, 0);
        } catch (RuntimeException | Error failure) {
            batch.fail(failure);
            throw failure;
        }
        return true;
    }

    /**
     * Rejects a reservation for which no storage worker has acquired the byte credit.
     */
    void stop(Throwable failure) {
        if (staged != null) {
            var batch = staged;
            staged = null;
            batch.release().run();
            batch.fail(failure);
        }
    }

    /**
     * Publishes exactly one mutation to the shared executor. Even a partial
     * append can receive a late quorum decision for an older durable prefix.
     */
    private void submit(LeaderAppendBatch batch, long qualifiedTail) {
        try {
            var log = storage.log();
            long previous = batch.entries().getFirst().index() - 1;
            long committed = log.commitIndex();
            var window = storage.orderedLog() != null && previous > committed
                    ? new AppendCommitWindow(committed, previous, timeline) : null;
            if (qualifiedTail > 0) {
                if (window == null || qualifiedTail != previous) {
                    throw new IllegalStateException("qualified commit lost its durable tail");
                }
                window.offer(qualifiedTail);
            }
            timeline.record(Stage.SUBMITTED, batch.entries());
            storage.submitAppend(window, () -> persist(batch, window),
                    () -> complete(batch, window), batch::fail);
        } catch (RuntimeException | Error failure) {
            batch.release().run();
            throw failure;
        }
    }

    /**
     * Storage worker only. A failed publication cannot authorize either result.
     */
    private void persist(LeaderAppendBatch batch, AppendCommitWindow window) {
        try {
            timeline.record(Stage.IO_BEGIN, batch.entries());
            if (window != null) {
                storage.orderedLog().appendAtPublication(batch.entries(), window);
                window.durable();
            } else {
                storage.log().append(batch.entries());
            }
            timeline.record(Stage.DURABLE, batch.entries());
        } finally {
            batch.release().run();
        }
    }

    /**
     * Rechecks any claim that missed publication before invoking receipt callbacks.
     */
    private void complete(LeaderAppendBatch batch, AppendCommitWindow window) {
        try {
            if (window != null && window.advanced()) {
                replication.publishedCommit(window.publishedIndex());
            }
            if (storage.orderedLog() == null) {
                replication.advanceCommit();
            } else {
                replication.advanceCommit(candidate -> combine(batch, candidate));
            }
        } catch (Throwable failure) {
            batch.fail(failure);
            throw failure;
        }
        batch.complete();
        if (admission.lifecycle().running()) {
            replication.sendAll();
        }
    }
}

package io.hyperraft.runtime.replica;

import io.hyperraft.consensus.leadership.ReplicaRole;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.observability.WriteTimeline.Stage;
import io.hyperraft.observability.metric.AppendBytesObservation;
import io.hyperraft.runtime.failure.RuntimeFailure;
import java.util.List;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

/**
 * Orders Leader reservations, peer sends and local durable receipts.
 *
 * <p>The dispatcher can retain one full successor behind a monotone operation.
 * The pipeline binds it against the submitted end and only sends it after
 * the predecessor is durable. Ordinary ordered mode can send during commit.
 */
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
final class LeaderAppendFlow {
    private final LeaderWriteAdmission admission;
    private final ReplicaStorage storage;
    private final LeaderReplicationFlow replication;
    private final ReplicaWriteTimeline timeline;
    private final AppendBytesObservation bytes;
    private final LeaderAppendOpportunity opportunity;
    private final PublicationCredit credit;
    private LeaderAppendBatch staged;

    void append(List<ReplicaInbox.Append> admitted) {
        var requests = admission.eligible(admitted);
        if (!requests.isEmpty()) {
            var first = bind(requests, storage.reservationBase());
            if (storage.permitsReservation()) {
                staged = first;
                send(replication.prepareAppend(first.entries()), List.of());
            } else {
                dispatch(first, 0, null);
            }
        }
    }

    private LeaderAppendBatch bind(List<ReplicaInbox.Append> requests, long previous) {
        var batch = LeaderAppendBatch.reserve(requests, previous, admission.election().currentTerm(), bytes);
        timeline.record(Stage.RESERVED, batch.entries());
        return batch;
    }

    /**
     * A pinned stale request must not complete ahead of an earlier append.
     */
    boolean stage() {
        if (!canTakeSuccessor()) {
            return false;
        }
        if (!storage.pipeline()) {
            return opportunity.tryTake(-1, this::append);
        }
        return opportunity.tryTake(admission.election().currentTerm(),
                requests -> staged = bind(requests, storage.reservationBase()));
    }

    boolean awaitingAck(long now) {
        return credit.occupied(now) && !replication.waitingForStorage()
                && admission.rejection() == null && opportunity.available()
                && replication.transmittingTail();
    }

    /**
     * An idle ACK gets the same opportunity as a disk completion. There is
     * no wait for future arrivals and no recursive handoff during active I/O.
     */
    boolean combineOnAcknowledgement(long candidate) {
        credit.qualified(candidate, System.nanoTime());
        return storage.pipeline() && combine(null, candidate);
    }

    private boolean combine(LeaderPublication predecessor, long candidate) {
        if (storage.pipeline() && staged != null) {
            return resume(candidate, predecessor);
        }
        if (!canTakeSuccessor()) {
            return false;
        }
        return opportunity.tryCarry(admission.election().currentTerm(), requests -> {
            try {
                dispatch(bind(requests, storage.log().lastIndex()), candidate, predecessor);
            } catch (RuntimeException | Error failure) {
                if (predecessor != null) {
                    predecessor.fail(failure);
                }
                throw failure;
            }
        });
    }

    private boolean canTakeSuccessor() {
        return staged == null && !replication.waitingForStorage() && admission.rejection() == null;
    }

    boolean resume() {
        credit.release();
        return resume(0, null);
    }

    /**
     * The previous worker must have published exactly the promised range.
     * An already sent reservation in ordered mode also needs its prior commit.
     */
    private boolean resume(long candidate, LeaderPublication predecessor) {
        if (staged == null) {
            return false;
        }
        var first = staged.entries().getFirst();
        if (admission.election().role() != ReplicaRole.LEADER
                || admission.election().currentTerm() != first.term()
                || storage.log().lastIndex() != first.index() - 1
                || (!storage.pipeline() && storage.log().commitIndex() != first.index() - 1)
                || (storage.pipeline() && admission.rejection() != null)) {
            throw new IllegalStateException("reserved append lost its prefix or admission");
        }
        var batch = staged;
        staged = null;
        if (storage.pipeline()) {
            dispatch(batch, candidate, predecessor);
        } else {
            var publication = LeaderPublication.single(batch);
            try {
                submit(publication, 0);
            } catch (RuntimeException | Error failure) {
                publication.release();
                publication.fail(failure);
                throw failure;
            }
        }
        return true;
    }

    void stop(Throwable failure) {
        credit.release();
        if (staged != null) {
            var batch = staged;
            staged = null;
            batch.release().run();
            batch.fail(failure);
        }
    }

    /**
     * Takes at most one already ready adjacent batch. No new command can
     * reach a peer before the storage executor owns both byte credits.
     */
    private void dispatch(LeaderAppendBatch first, long candidate, LeaderPublication predecessor) {
        var publication = LeaderPublication.single(first);
        List<ReplicaInbox.Append> extra = List.of();
        AppendReplicationPlan sends;
        try {
            if (storage.pipeline() && canTakeSuccessor()) {
                var last = first.entries().getLast();
                extra = opportunity.adjacent(last.term(), first.entries().size());
                if (!extra.isEmpty()) {
                    publication = LeaderPublication.pair(first, bind(extra, last.index()));
                }
            }
            sends = replication.prepareAppend(first.entries());
            submit(publication, candidate);
        } catch (RuntimeException | Error failure) {
            publication.release();
            if (predecessor != null) {
                predecessor.fail(failure);
            }
            first.requests().forEach(request -> request.result().completeExceptionally(failure));
            extra.forEach(request -> request.result().completeExceptionally(failure));
            throw failure;
        }
        send(sends, publication.continuation());
    }

    private void send(AppendReplicationPlan sends, List<LogEntry> next) {
        try {
            replication.sendAppend(sends, next);
        } catch (RuntimeFailure failure) {
            throw new IllegalStateException("replicated append outcome is unknown", failure);
        }
    }

    private void submit(LeaderPublication batch, long candidate) {
        var window = batch.window(storage, candidate, timeline);
        timeline.record(Stage.SUBMITTED, batch.entries());
        storage.submitAppend(batch.entries().getLast().index(), window,
                () -> batch.persist(storage, window, timeline),
                () -> complete(batch, window), batch::fail);
    }

    /**
     * Rechecks any claim that missed publication before invoking receipt callbacks.
     */
    private void complete(LeaderPublication batch, AppendCommitWindow window) {
        try {
            if (window != null && window.advanced()) {
                replication.publishedCommit(window.publishedIndex());
            }
            if (storage.orderedLog() == null) {
                replication.advanceCommit();
            } else {
                replication.advanceCommit(candidate -> combine(batch, candidate));
            }
            if (storage.pipeline() && !storage.busy() && replication.transmittingTail()) {
                credit.acquire(System.nanoTime());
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

package io.hyperraft.runtime.replica;

import io.hyperraft.core.log.LogEntry;
import io.hyperraft.observability.WriteTimeline.Stage;
import io.hyperraft.runtime.failure.RuntimeFailure;
import java.util.List;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

/**
 * Orders Leader reservations, peer sends and local durable receipts.
 *
 * <p>The dispatcher can retain a bounded successor behind a monotone
 * operation. Only a stable durable prefix permits early offers. Local
 * storage never executes a later publication ahead of its predecessor.
 */
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
final class LeaderAppendFlow {
    private final LeaderWriteAdmission admission;
    private final ReplicaStorage storage;
    private final LeaderReplicationFlow replication;
    private final ReplicaWriteTimeline timeline;
    private final LeaderReservations reservations;
    private final LeaderAppendOpportunity opportunity;
    private final PublicationCredit credit;

    void append(List<ReplicaInbox.Append> admitted) {
        var requests = admission.eligible(admitted);
        if (!requests.isEmpty()) {
            var first = bind(requests, storage.reservationBase());
            if (storage.permitsReservation()) {
                reservations.hold(first);
                send(replication.prepareAppend(first.entries()), List.of());
            } else {
                dispatch(LeaderPublication.single(first), 0, null, null);
            }
        }
    }

    private LeaderAppendBatch bind(List<ReplicaInbox.Append> requests, long previous) {
        return reservations.bind(requests, previous, admission.election().currentTerm());
    }

    /**
     * A pinned stale request must not complete ahead of an earlier append.
     */
    boolean stage() {
        boolean staged = reserve();
        // A reservation can predate local completion. Recheck all barriers
        // on the idle turn, after draining replies and servicing retries.
        if (reservations.canOfferWhilePaced() && !storage.busy() && canReserve()
                && opportunity.available() && !opportunity.inbox().priorityWork()
                && credit.occupied(System.nanoTime()) && replication.transmittingTail()) {
            return reservations.offerWhilePaced(replication) || staged;
        }
        return staged;
    }

    private boolean reserve() {
        if (reservations.occupied()) {
            if (!reservations.canExtend() || !canReserve() || !reservations.extend(opportunity)) {
                return false;
            }
            reservations.offerDuringCommit(storage, replication);
            return true;
        }
        if (!canReserve()) {
            return false;
        }
        if (!storage.pipeline()) {
            return opportunity.tryTake(-1, this::append);
        }
        return opportunity.tryTake(admission.election().currentTerm(), requests -> {
            reservations.hold(bind(requests, storage.reservationBase()));
            reservations.extend(opportunity);
            reservations.offerDuringCommit(storage, replication);
        });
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

    /**
     * A held reservation already has a carrier. Only an idle, fully
     * qualified tail can benefit from clearing one queued peer barrier.
     */
    boolean needsCarrier(long candidate) {
        return !storage.busy() && !reservations.occupied()
                && candidate == storage.log().lastIndex() && opportunity.available() && canReserve();
    }

    private boolean combine(LeaderPublication predecessor, long candidate) {
        if (storage.pipeline() && reservations.occupied()) {
            return resume(candidate, predecessor);
        }
        if (reservations.occupied() || !canReserve()) {
            return false;
        }
        return opportunity.tryCarry(admission.election().currentTerm(), requests -> {
            try {
                var publication = LeaderPublication.single(bind(requests, storage.log().lastIndex()));
                dispatch(publication, candidate, predecessor, null);
            } catch (RuntimeException | Error failure) {
                if (predecessor != null) {
                    predecessor.fail(failure);
                }
                throw failure;
            }
        });
    }

    private boolean canReserve() {
        return !replication.waitingForStorage() && admission.rejection() == null;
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
        if (!reservations.occupied()) {
            return false;
        }
        var handoff = reservations.take(storage, admission);
        var publication = handoff.publication();
        if (storage.pipeline()) {
            dispatch(publication, candidate, predecessor, handoff);
        } else {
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
        reservations.stop(failure);
    }

    /**
     * Fills at most one vacant batch slot. Peer windows exclude offers
     * already in flight or awaiting local durability after a tail commit.
     */
    private void dispatch(LeaderPublication publication, long candidate, LeaderPublication predecessor,
                          LeaderReservations.Handoff handoff) {
        var first = publication.first();
        List<ReplicaInbox.Append> extra = List.of();
        AppendReplicationPlan sends;
        try {
            if (storage.pipeline() && publication.second() == null && canReserve()) {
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
            publication.fail(failure);
            if (publication.second() == null) {
                extra.forEach(request -> request.result().completeExceptionally(failure));
            }
            throw failure;
        }
        send(sends, publication.continuation());
        if (handoff != null) {
            handoff.continueIfPaired(replication, publication);
        }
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
        storage.submitAppend(batch, window,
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
                replication.advanceCommit(candidate -> combine(batch, candidate), this::combineOnAcknowledgement);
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

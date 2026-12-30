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
    private final PublicationSchedule schedule;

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
        boolean staged = opportunity.inbox().reservationReady() && reserve();
        // A reservation can predate local completion. Recheck all barriers
        // on the idle turn, after draining replies and servicing retries.
        if (reservations.canOfferWhilePaced() && !storage.busy() && canReserve()
                && opportunity.available() && !opportunity.inbox().priorityWork()
                && schedule.mayOfferSingle(System.nanoTime()) && replication.transmittingTail()) {
            return reservations.offerWhilePaced(replication) || staged;
        }
        return staged;
    }

    /**
     * Gives work admitted during completion processing one final opportunity
     * to join the qualified prefix. Do not wait for a new client, shorten the
     * existing carrier deadline or bypass a peer or control barrier.
     */
    void stageCommitCarrier() {
        if (!storage.persistingTailCommit() || !reservations.canAttachToTail() || !canReserve()) {
            return;
        }
        long term = admission.election().currentTerm();
        opportunity.tryCarry(term, requests -> {
            reservations.hold(bind(requests, storage.reservationBase()));
            reservations.offerDuringCommit(storage, replication);
        });
    }

    private boolean reserve() {
        if (reservations.occupied()) {
            if (reserveWhole()) {
                return true;
            }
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
            if (!reserveWhole()) {
                reservations.extend(opportunity);
                reservations.offerDuringCommit(storage, replication);
            }
        });
    }

    /**
     * Only an unoffered reservation can be transferred. A tail commit
     * keeps its original single-carrier and standalone fallback rules.
     */
    private boolean reserveWhole() {
        return reservations.canOfferWhilePaced() && replication.widePublication()
                && !storage.persistingTailCommit() && canReserve() && reservations.reserveWhole(opportunity);
    }

    boolean awaitingAck(long now) {
        return schedule.waiting(admission.election().currentTerm(), now)
                && (!schedule.deferred() || !opportunity.inbox().controlPending())
                && !replication.waitingForStorage()
                && admission.rejection() == null && opportunity.available()
                && replication.transmittingTail();
    }

    /**
     * An idle ACK gets the same opportunity as a disk completion. There is
     * no wait for future arrivals and no recursive handoff during active I/O.
     */
    boolean combineOnAcknowledgement(long candidate) {
        schedule.qualified(candidate, System.nanoTime());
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

    /**
     * Yield only for an existing successor and an offered second half that
     * can still reach quorum. The normal dispatcher handles replies and
     * interrupts the wait for non-ACK work. No predecessor is retained.
     */
    private boolean deferSplit(long candidate) {
        return schedule.tracksPair() && schedule.split(admission.election().currentTerm(), candidate,
                        storage.log().lastIndex(), System.nanoTime())
                && !opportunity.inbox().controlPending()
                && (reservations.occupied() || opportunity.inbox().reservationReady())
                && canReserve() && opportunity.available() && replication.transmittingTail();
    }

    private boolean combine(LeaderPublication predecessor, long candidate) {
        if (deferSplit(candidate)) {
            schedule.defer();
            return true;
        }
        schedule.release();
        if (storage.pipeline() && reservations.occupied()) {
            return resume(candidate, predecessor);
        }
        if (reservations.occupied() || admission.rejection() != null) {
            return false;
        }
        long term = admission.election().currentTerm();
        if (replication.waitingForStorage()) {
            if (!opportunity.available() || !replication.claimPairTurn()) {
                return false;
            }
            var pair = opportunity.inbox().takePair(term);
            if (pair == null) {
                return false;
            }
            var publication = reservations.bindPair(pair, storage.log().lastIndex(), term);
            dispatch(publication, candidate, predecessor, null);
            return true;
        }
        boolean carried = opportunity.tryCarry(term, requests -> {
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
        if (carried) {
            return true;
        }
        var prior = schedule.priorApply();
        if (!prior.enabled()) {
            return false;
        }
        var demand = opportunity.demand(term);
        return prior.begin(term, candidate, System.nanoTime(), demand);
    }

    boolean priorApplyPending() {
        return schedule.priorApply().pending();
    }

    /**
     * Recheck the seal, independent Apply and bounded ingress forecast.
     * Requalify the live prefix on exit, even for standalone publication.
     */
    boolean yieldToPriorApply() {
        var prior = schedule.priorApply();
        long term = admission.election().currentTerm();
        var demand = canReserve() ? opportunity.demand(term) : PriorApplyTurn.Demand.DISPATCH;
        if (prior.keepWaiting(term, System.nanoTime(), demand)) {
            return true;
        }
        replication.advanceCommit(this::combineOnAcknowledgement, this::combineOnAcknowledgement);
        return false;
    }

    private boolean canReserve() {
        return !replication.waitingForStorage() && admission.rejection() == null;
    }

    boolean resume() {
        if (schedule.release()) {
            // Recalculate the current-term prefix after timeout, cold work,
            // an ineligible head or loss of the offered quorum.
            replication.advanceCommit(this::combineOnAcknowledgement, this::combineOnAcknowledgement);
            if (storage.busy() || priorApplyPending()) {
                return true;
            }
        }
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
        schedule.priorApply().reset();
        schedule.release();
        reservations.stop(failure);
    }

    /**
     * Fills only complete adjacent batch slots. Peer windows exclude offers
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
            if (publication.fullPair() && (handoff == null || handoff.offered() == null)
                    && replication.widePublication() && canReserve()) {
                publication = reservations.extendPublication(publication, opportunity);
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
        if (publication.third() == null) {
            send(sends, publication.continuation());
        } else {
            replication.sendThree(sends, publication);
        }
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
        long submitted = schedule.priorApply().enabled() ? System.nanoTime() : 0;
        storage.submitAppend(batch, window,
                () -> batch.persist(storage, window, timeline),
                () -> complete(batch, window, submitted), batch::fail);
    }

    /**
     * Rechecks any claim that missed publication before invoking receipt callbacks.
     */
    private void complete(LeaderPublication batch, AppendCommitWindow window, long submitted) {
        try {
            var prior = schedule.priorApply();
            schedule.collected(batch, submitted, System.nanoTime());
            if (window != null && window.advanced()) {
                if (prior.enabled() && batch.second() == null) {
                    var last = batch.entries().getLast();
                    prior.published(last.term(), window.publishedIndex(), last.index(), window.releasedEntries(),
                            submitted, System.nanoTime(), opportunity.inbox().fullAppend(batch.entries().size()));
                }
                replication.publishedCommit(window.publishedIndex());
            }
            if (storage.orderedLog() == null) {
                replication.advanceCommit();
            } else {
                replication.advanceCommit(candidate -> combine(batch, candidate), this::combineOnAcknowledgement);
            }
            if (storage.pipeline() && !storage.busy() && replication.transmittingTail()) {
                schedule.acquire(System.nanoTime());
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
